package com.hypeman.media.service;

import com.hypeman.media.model.VideoEdits;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Turns an uploaded video into what the app plays, by running ffprobe and ffmpeg (both must be on the PATH). Loudness is
 * normalized everywhere, so every pack yells about as loud as the next.
 */
@Service
public class ClipTranscoder {

    private static final Logger log = LoggerFactory.getLogger(ClipTranscoder.class);
    private static final long TIMEOUT_SECONDS = 120;
    /** Streaming loudness, with headroom so a shout doesn't clip. */
    private static final String LOUDNORM = "loudnorm=I=-14:TP=-1.5:LRA=11";

    private final JsonMapper json;

    ClipTranscoder(JsonMapper json) {
        this.json = json;
    }

    /** What's in the file, without converting anything. */
    public Probe probe(Path source) {
        Path report = source.resolveSibling("probe.json");
        run(List.of("ffprobe", "-v", "error", "-print_format", "json", "-show_entries", "format=duration:stream=codec_type",
                source.toString()), report, "We couldn't read that file. Upload a video or an audio file.");
        try {
            JsonNode root = json.readTree(Files.readString(report));
            boolean video = false;
            boolean audio = false;
            for (JsonNode stream : root.path("streams")) {
                video |= "video".equals(stream.path("codec_type").asString());
                audio |= "audio".equals(stream.path("codec_type").asString());
            }
            long durationMs = Math.round(Double.parseDouble(root.path("format").path("duration").asString("0")) * 1000);
            return new Probe(durationMs, video, audio);
        } catch (IOException | JacksonException | NumberFormatException e) {
            throw new TranscodeException("We couldn't read that file. Upload a video or an audio file.", e);
        }
    }

    /**
     * Writes video.mp4 (H.264 and AAC, at most 1280 tall, ready to stream), audio.m4a, alarm.caf (16-bit PCM, which iOS
     * takes as a notification sound) and thumb.jpg into {@code outputDir}, all from the part of the source that starts at
     * {@code startMs} and lasts {@code lengthMs}.
     *
     * @param startMs  0 for the beginning of the video
     * @param lengthMs the whole video's length from {@link #probe}, or the trimmed part's; the thumbnail comes from the
     *                 middle of short clips
     */
    public Outputs transcode(Path source, Path outputDir, long startMs, long lengthMs) {
        return transcode(source, outputDir, startMs, lengthMs, null);
    }

    /** @param edits crop, rotation, mirroring, the still and a volume boost; null for none */
    public Outputs transcode(Path source, Path outputDir, long startMs, long lengthMs, VideoEdits edits) {
        String failed = "We couldn't convert that video. Try exporting it again as an MP4.";
        Path video = outputDir.resolve("video.mp4");
        Path audio = outputDir.resolve("audio.m4a");
        Path alarm = outputDir.resolve("alarm.caf");
        Path thumb = outputDir.resolve("thumb.jpg");
        Path ffmpegLog = outputDir.resolve("ffmpeg.log");
        List<String> part = List.of("-ss", seconds(startMs), "-t", seconds(lengthMs));
        String picture = pictureFilters(edits);
        String sound = soundFilters(edits);
        run(ffmpeg(part, source, "-map", "0:v:0", "-map", "0:a:0", "-vf", join(picture, "scale=-2:'min(1280,trunc(ih/2)*2)'"),
                "-c:v", "libx264", "-preset", "veryfast", "-crf", "23", "-pix_fmt", "yuv420p",
                "-af", sound, "-c:a", "aac", "-b:a", "128k", "-ar", "48000",
                "-movflags", "+faststart", "-map_metadata", "-1", video.toString()), ffmpegLog, failed);
        run(ffmpeg(part, source, "-map", "0:a:0", "-vn", "-af", sound, "-c:a", "aac", "-b:a", "128k", "-ar", "48000",
                "-map_metadata", "-1", audio.toString()), ffmpegLog, failed);
        run(ffmpeg(part, source, "-map", "0:a:0", "-vn", "-af", sound, "-ac", "1", "-ar", "44100", "-c:a", "pcm_s16le",
                "-map_metadata", "-1", alarm.toString()), ffmpegLog, failed);
        long stillAt = edits != null && edits.stillMs() != null
                ? Math.min(edits.stillMs(), Math.max(0, lengthMs - 100))
                : Math.min(1_000, lengthMs / 2);
        run(ffmpeg(List.of("-ss", seconds(startMs + stillAt)), source, "-frames:v", "1", "-vf", join(picture, "scale=-2:480"),
                "-q:v", "4", thumb.toString()), ffmpegLog, failed);
        return new Outputs(video, audio, alarm, thumb);
    }

    /**
     * The same four files from a sound-only clip (a voice memo, say): the video is the {@code still} picture held for
     * the sound's length, 720×1280, filled edge to edge; the thumbnail is the still. Only the volume boost of the edits
     * applies.
     *
     * @param still the pack's cover, or the Hazard still
     */
    public Outputs transcodeSoundOnly(Path source, Path outputDir, long startMs, long lengthMs, Path still, VideoEdits edits) {
        String failed = "We couldn't convert that sound. Try exporting it again as an M4A or MP3.";
        Path video = outputDir.resolve("video.mp4");
        Path audio = outputDir.resolve("audio.m4a");
        Path alarm = outputDir.resolve("alarm.caf");
        Path thumb = outputDir.resolve("thumb.jpg");
        Path ffmpegLog = outputDir.resolve("ffmpeg.log");
        List<String> part = List.of("-ss", seconds(startMs), "-t", seconds(lengthMs));
        String sound = soundFilters(edits);
        String fill = "scale=720:1280:force_original_aspect_ratio=increase,crop=720:1280";
        List<String> command = new ArrayList<>(List.of("ffmpeg", "-nostdin", "-y", "-v", "error",
                "-loop", "1", "-framerate", "30", "-i", still.toString()));
        command.addAll(part);
        command.addAll(List.of("-i", source.toString(), "-map", "0:v:0", "-map", "1:a:0", "-vf", fill + ",format=yuv420p",
                "-c:v", "libx264", "-preset", "veryfast", "-tune", "stillimage", "-crf", "28",
                "-af", sound, "-c:a", "aac", "-b:a", "128k", "-ar", "48000", "-shortest",
                "-movflags", "+faststart", "-map_metadata", "-1", video.toString()));
        run(command, ffmpegLog, failed);
        run(ffmpeg(part, source, "-map", "0:a:0", "-vn", "-af", sound, "-c:a", "aac", "-b:a", "128k", "-ar", "48000",
                "-map_metadata", "-1", audio.toString()), ffmpegLog, failed);
        run(ffmpeg(part, source, "-map", "0:a:0", "-vn", "-af", sound, "-ac", "1", "-ar", "44100", "-c:a", "pcm_s16le",
                "-map_metadata", "-1", alarm.toString()), ffmpegLog, failed);
        run(List.of("ffmpeg", "-nostdin", "-y", "-v", "error", "-i", still.toString(), "-frames:v", "1",
                "-vf", fill + ",scale=-2:480", "-q:v", "4", thumb.toString()), ffmpegLog, failed);
        return new Outputs(video, audio, alarm, thumb);
    }

    /** Rotation, then mirroring, then the crop, which is in fractions of the picture as it looks after both. */
    static String pictureFilters(VideoEdits edits) {
        if (edits == null) {
            return "";
        }
        List<String> filters = new ArrayList<>();
        switch (edits.rotation()) {
            case 90 -> filters.add("transpose=clock");
            case 180 -> filters.add("hflip,vflip");
            case 270 -> filters.add("transpose=cclock");
            default -> { }
        }
        if (edits.flipped()) {
            filters.add("hflip");
        }
        if (edits.crop() != null) {
            VideoEdits.Crop crop = edits.crop();
            // Even sizes, which H.264 needs.
            filters.add(String.format(Locale.ROOT, "crop=trunc(iw*%.4f/2)*2:trunc(ih*%.4f/2)*2:trunc(iw*%.4f):trunc(ih*%.4f)",
                    crop.width(), crop.height(), crop.x(), crop.y()));
        }
        return String.join(",", filters);
    }

    /** Every clip's loudness, then the boost on top, with a limiter so a boosted shout doesn't distort. */
    static String soundFilters(VideoEdits edits) {
        if (edits == null || edits.gain() <= 0) {
            return LOUDNORM;
        }
        return LOUDNORM + String.format(Locale.ROOT, ",volume=%.1fdB,alimiter=limit=0.89", edits.gain());
    }

    private static String join(String first, String then) {
        return first.isEmpty() ? then : first + "," + then;
    }

    /** Input options before -i, so ffmpeg seeks to the part instead of decoding everything before it. */
    private static List<String> ffmpeg(List<String> inputOptions, Path source, String... outputArgs) {
        List<String> command = new ArrayList<>(List.of("ffmpeg", "-nostdin", "-y", "-v", "error"));
        command.addAll(inputOptions);
        command.addAll(List.of("-i", source.toString()));
        command.addAll(List.of(outputArgs));
        return command;
    }

    private static String seconds(long ms) {
        return String.format(Locale.ROOT, "%.3f", ms / 1000.0);
    }

    /** Runs a command to completion, its output going to {@code output}; any failure is a TranscodeException. */
    private static void run(List<String> command, Path output, String reason) {
        Process process;
        try {
            process = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(output.toFile()).start();
        } catch (IOException e) {
            log.error("Could not start {}; is it installed and on the PATH?", command.getFirst(), e);
            throw new TranscodeException("Video processing isn't available right now. Try completing the upload again later.", e);
        }
        try {
            if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                throw new TranscodeException(reason, new IOException(command.getFirst() + " timed out"));
            }
        } catch (InterruptedException e) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
            throw new TranscodeException(reason, e);
        }
        if (process.exitValue() != 0) {
            String details;
            try {
                details = Files.readString(output);
            } catch (IOException e) {
                details = "(no output)";
            }
            log.warn("{} exited with {}: {}", command.getFirst(), process.exitValue(), details.strip());
            throw new TranscodeException(reason, new IOException(command.getFirst() + " exited with " + process.exitValue()));
        }
    }

    public record Probe(long durationMs, boolean hasVideo, boolean hasAudio) {
    }

    public record Outputs(Path video, Path audio, Path alarm, Path thumb) {
    }

    /** A video that can't be processed. The message is for the uploader. */
    public static class TranscodeException extends RuntimeException {

        public TranscodeException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
