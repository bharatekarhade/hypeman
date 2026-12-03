package com.hypeman.pack.service;

import com.hypeman.media.model.VideoEdits;
import com.hypeman.media.service.ClipTranscoder;
import com.hypeman.media.service.ClipTranscoder.Outputs;
import com.hypeman.media.service.ClipTranscoder.Probe;
import com.hypeman.media.service.ClipTranscoder.TranscodeException;
import com.hypeman.media.service.MediaStorage;
import com.hypeman.pack.model.Clip;
import com.hypeman.pack.model.ClipTrim;
import com.hypeman.pack.model.ClipUploadedEvent;
import com.hypeman.pack.model.Pack;
import com.hypeman.pack.repository.ClipRepository;
import com.hypeman.pack.repository.PackRepository;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Processes each uploaded clip once its upload is confirmed: the original is downloaded, checked, converted, and the
 * results uploaded beside it. One clip at a time, off the request thread, since ffmpeg is CPU-heavy and the server is
 * small. The clip ends READY or FAILED with a reason the uploader can act on.
 */
@Service
public class ClipProcessor {

    private static final Logger log = LoggerFactory.getLogger(ClipProcessor.class);
    /** The app's ClipRole.maxDuration is 15 seconds; the slack covers encoder padding. */
    private static final long MAX_DURATION_MS = 15_500;
    /** A video to trim can be longer, but not so long that converting a part of it gets slow. */
    private static final long MAX_SOURCE_MS = 180_500;

    private final ClipRepository clipRepository;
    private final PackRepository packRepository;
    private final MediaStorage mediaStorage;
    private final ClipTranscoder transcoder;
    private final TransactionTemplate newTransaction;
    private final ExecutorService queue = Executors.newSingleThreadExecutor(Thread.ofPlatform().name("clip-processing").factory());

    ClipProcessor(ClipRepository clipRepository, PackRepository packRepository, MediaStorage mediaStorage, ClipTranscoder transcoder,
                  PlatformTransactionManager transactions) {
        this.clipRepository = clipRepository;
        this.packRepository = packRepository;
        this.mediaStorage = mediaStorage;
        this.transcoder = transcoder;
        this.newTransaction = new TransactionTemplate(transactions);
        this.newTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** Only after commit, so the queue never sees a clip whose PROCESSING status was rolled back. */
    @TransactionalEventListener
    void onUploaded(ClipUploadedEvent event) {
        queue.execute(() -> process(event.clipId(), event.sourceKey(), event.trim(), event.edits()));
    }

    /**
     * @param trim  the part of the original to keep, or null for all of it
     * @param edits crop, rotation and the rest, or null for none
     */
    void process(UUID clipId, String sourceKey, ClipTrim trim, VideoEdits edits) {
        Path workDir = null;
        try {
            workDir = Files.createTempDirectory("clip-");
            Path source = workDir.resolve("source");
            mediaStorage.download(sourceKey, source);
            Probe probe = transcoder.probe(source);
            if (!probe.hasAudio()) {
                throw new TranscodeException(probe.hasVideo()
                        ? "That video has no sound. A clip needs someone yelling in it."
                        : "That file has no sound or video. Upload a video or an audio file.", null);
            }
            long startMs = 0;
            long lengthMs = probe.durationMs();
            if (trim == null && probe.durationMs() > MAX_DURATION_MS) {
                throw new TranscodeException("Clips can be up to 15 seconds; this one is " + Math.round(probe.durationMs() / 1000.0) + ".", null);
            }
            if (trim != null) {
                if (probe.durationMs() > MAX_SOURCE_MS) {
                    throw new TranscodeException("Videos to trim can be up to 3 minutes; this one is " + minutes(probe.durationMs()) + ".", null);
                }
                if (trim.startMs() >= probe.durationMs()) {
                    throw new TranscodeException("The part to keep starts after the video ends. Choose it again.", null);
                }
                startMs = trim.startMs();
                lengthMs = Math.min(trim.endMs(), probe.durationMs()) - startMs;
            }
            // A sound-only clip (a voice memo) is shown on the pack's cover, or the Hazard still.
            Outputs outputs = probe.hasVideo()
                    ? transcoder.transcode(source, workDir, startMs, lengthMs, edits)
                    : transcoder.transcodeSoundOnly(source, workDir, startMs, lengthMs, stillFor(clipId, workDir), edits);
            long clipLengthMs = lengthMs;
            String videoKey = processedKey(sourceKey, "video", "mp4");
            String audioKey = processedKey(sourceKey, "audio", "m4a");
            String alarmKey = processedKey(sourceKey, "alarm", "caf");
            String thumbKey = processedKey(sourceKey, "thumb", "jpg");
            mediaStorage.upload(videoKey, outputs.video(), "video/mp4");
            mediaStorage.upload(audioKey, outputs.audio(), "audio/mp4");
            mediaStorage.upload(alarmKey, outputs.alarm(), "audio/x-caf");
            mediaStorage.upload(thumbKey, outputs.thumb(), "image/jpeg");
            finish(clipId, sourceKey,
                    clip -> clip.markReady(videoKey, audioKey, alarmKey, thumbKey, (int) clipLengthMs),
                    clip -> {
                        clip.replacementReady(videoKey, audioKey, alarmKey, thumbKey, (int) clipLengthMs);
                        packRepository.findById(clip.getPackId()).ifPresent(Pack::contentChanged);
                    });
        } catch (TranscodeException e) {
            finish(clipId, sourceKey, clip -> clip.markFailed(e.getMessage()), clip -> clip.replacementFailed(e.getMessage()));
        } catch (RuntimeException | IOException e) {
            log.error("Processing clip {} failed", clipId, e);
            String reason = "Processing failed on our side. Complete the upload again to retry.";
            finish(clipId, sourceKey, clip -> clip.markFailed(reason), clip -> clip.replacementFailed(reason));
        } finally {
            deleteQuietly(workDir);
        }
    }

    /**
     * Applies the outcome to whichever video this was: the clip's own, or a live clip's replacement. A newer upload makes
     * this run moot, and then nothing changes.
     */
    private void finish(UUID clipId, String sourceKey, Consumer<Clip> live, Consumer<Clip> replacement) {
        try {
            newTransaction.executeWithoutResult(status -> clipRepository.findById(clipId).ifPresent(clip -> {
                if (sourceKey.equals(clip.getPendingSourceKey())) {
                    replacement.accept(clip);
                } else if (sourceKey.equals(clip.getSourceKey())) {
                    live.accept(clip);
                }
            }));
        } catch (RuntimeException e) {
            log.error("Could not record the processing result for clip {}", clipId, e);
        }
    }

    /** The picture a sound-only clip shows: its pack's cover, else the Hazard still that ships with the server. */
    private Path stillFor(UUID clipId, Path workDir) throws IOException {
        Path still = workDir.resolve("still");
        String cover = clipRepository.findById(clipId)
                .flatMap(clip -> packRepository.findById(clip.getPackId()))
                .map(Pack::getPhotoKey)
                .orElse(null);
        if (cover != null) {
            mediaStorage.download(cover, still);
            return still;
        }
        try (InputStream hazard = new ClassPathResource("media/hazard-still.png").getInputStream()) {
            Files.copy(hazard, still);
        }
        return still;
    }

    /** 3:20 for 200 seconds. */
    private static String minutes(long ms) {
        long seconds = Math.round(ms / 1000.0);
        return seconds / 60 + ":" + String.format(Locale.ROOT, "%02d", seconds % 60);
    }

    /** packs/P/start/source-A.mov becomes packs/P/start/video-A.mp4, so each upload attempt's files stay together. */
    static String processedKey(String sourceKey, String kind, String extension) {
        int slash = sourceKey.lastIndexOf('/');
        String attempt = sourceKey.substring(slash + 1).replaceFirst("^source-", "").replaceFirst("\\.[^.]+$", "");
        return sourceKey.substring(0, slash + 1) + kind + "-" + attempt + "." + extension;
    }

    private static void deleteQuietly(Path dir) {
        if (dir == null) {
            return;
        }
        try (Stream<Path> paths = Files.walk(dir)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
        } catch (IOException | UncheckedIOException e) {
            log.warn("Could not delete {}", dir, e);
        }
    }

    /** Lets the clip in progress finish on a normal shutdown; anything still queued is retried by completing again. */
    @PreDestroy
    void shutdown() throws InterruptedException {
        queue.shutdown();
        queue.awaitTermination(30, TimeUnit.SECONDS);
    }
}
