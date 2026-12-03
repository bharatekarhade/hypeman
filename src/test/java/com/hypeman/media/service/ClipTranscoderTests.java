package com.hypeman.media.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.hypeman.media.model.VideoEdits;
import com.hypeman.media.service.ClipTranscoder.Outputs;
import com.hypeman.media.service.ClipTranscoder.Probe;
import com.hypeman.media.service.ClipTranscoder.TranscodeException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The real ffmpeg and ffprobe on clips ffmpeg generates itself: a test pattern with a tone. Skipped where ffmpeg isn't
 * installed (brew install ffmpeg); the production image has it.
 */
class ClipTranscoderTests {

    private final JsonMapper json = JsonMapper.builder().build();
    private final ClipTranscoder transcoder = new ClipTranscoder(json);

    private static final boolean FFMPEG = installed("ffmpeg") && installed("ffprobe");

    @TempDir
    Path dir;

    @BeforeEach
    void needsFfmpeg() {
        assumeTrue(FFMPEG, "ffmpeg and ffprobe aren't installed (brew install ffmpeg)");
    }

    @Test
    void probeFindsTheStreamsAndDuration() throws Exception {
        Path source = generate("portrait.mov", "720x1280", true, 3);

        Probe probe = transcoder.probe(source);

        assertThat(probe.hasVideo()).isTrue();
        assertThat(probe.hasAudio()).isTrue();
        assertThat(probe.durationMs()).isBetween(2_900L, 3_200L);
    }

    @Test
    void probeSeesAVideoWithNoSound() throws Exception {
        assertThat(transcoder.probe(generate("silent.mp4", "720x1280", false, 2)).hasAudio()).isFalse();
    }

    @Test
    void transcodingMakesTheFourFilesTheAppNeeds() throws Exception {
        Path source = generate("big.mov", "1440x2560", true, 3);

        Outputs outputs = transcoder.transcode(source, dir, 0, 3_000);

        JsonNode video = streams(outputs.video());
        assertThat(codecs(video)).containsExactly("h264", "aac");
        assertThat(video.path("streams").get(0).path("height").asInt()).isEqualTo(1280);
        assertThat(video.path("streams").get(0).path("width").asInt()).isEqualTo(720);
        assertThat(codecs(streams(outputs.audio()))).containsExactly("aac");
        JsonNode alarm = streams(outputs.alarm());
        assertThat(codecs(alarm)).containsExactly("pcm_s16le");
        assertThat(alarm.path("format").path("format_name").asString()).isEqualTo("caf");
        assertThat(alarm.path("streams").get(0).path("channels").asInt()).isEqualTo(1);
        assertThat(codecs(streams(outputs.thumb()))).containsExactly("mjpeg");
        assertThat(streams(outputs.thumb()).path("streams").get(0).path("height").asInt()).isEqualTo(480);
    }

    @Test
    void aSmallVideoIsNotScaledUp() throws Exception {
        Outputs outputs = transcoder.transcode(generate("small.mp4", "360x640", true, 1), dir, 0, 1_000);

        assertThat(streams(outputs.video()).path("streams").get(0).path("height").asInt()).isEqualTo(640);
    }

    @Test
    void onlyTheChosenPartIsKept() throws Exception {
        Path source = generate("long.mp4", "720x1280", true, 8);

        Outputs outputs = transcoder.transcode(source, dir, 2_500, 3_000);

        assertThat(transcoder.probe(outputs.video()).durationMs()).isBetween(2_900L, 3_200L);
        assertThat(transcoder.probe(outputs.audio()).durationMs()).isBetween(2_900L, 3_200L);
        assertThat(transcoder.probe(outputs.alarm()).durationMs()).isBetween(2_900L, 3_200L);
    }

    @Test
    void aSidewaysLandscapeVideoIsRotatedAndCroppedToVertical() throws Exception {
        Path source = generate("landscape.mp4", "1280x720", true, 2);
        // Turned upright it's 720 wide and 1280 tall; keep the middle half of its width.
        VideoEdits edits = new VideoEdits(new VideoEdits.Crop(0.25, 0, 0.5, 1), 90, true, 500, 3.0);

        Outputs outputs = transcoder.transcode(source, dir, 0, 2_000, edits);

        JsonNode video = streams(outputs.video()).path("streams").get(0);
        assertThat(video.path("width").asInt()).isEqualTo(360);
        assertThat(video.path("height").asInt()).isEqualTo(1280);
        assertThat(streams(outputs.thumb()).path("streams").get(0).path("height").asInt()).isEqualTo(480);
        assertThat(streams(outputs.thumb()).path("streams").get(0).path("width").asInt()).isEqualTo(136);
    }

    @Test
    void theFiltersFollowTheEdits() {
        assertThat(ClipTranscoder.pictureFilters(null)).isEmpty();
        assertThat(ClipTranscoder.pictureFilters(new VideoEdits(null, 270, false, null, null))).isEqualTo("transpose=cclock");
        assertThat(ClipTranscoder.pictureFilters(new VideoEdits(null, 180, true, null, null))).isEqualTo("hflip,vflip,hflip");
        assertThat(ClipTranscoder.soundFilters(new VideoEdits(null, null, null, null, 0.0))).doesNotContain("volume");
        assertThat(ClipTranscoder.soundFilters(new VideoEdits(null, null, null, null, 4.5))).endsWith(",volume=4.5dB,alimiter=limit=0.89");
    }

    @Test
    void aSoundOnlyClipBecomesAVideoOfTheStill() throws Exception {
        Path sound = dir.resolve("memo.m4a");
        assertThat(new ProcessBuilder("ffmpeg", "-v", "error", "-f", "lavfi", "-i", "sine=frequency=440:duration=4",
                "-c:a", "aac", sound.toString()).inheritIO().start().waitFor()).isZero();
        Path still = Path.of("src/main/resources/media/hazard-still.png");

        Probe probe = transcoder.probe(sound);
        Outputs outputs = transcoder.transcodeSoundOnly(sound, dir, 500, 3_000, still, new VideoEdits(null, null, null, null, 2.0));

        assertThat(probe.hasVideo()).isFalse();
        JsonNode video = streams(outputs.video());
        assertThat(codecs(video)).containsExactly("h264", "aac");
        assertThat(video.path("streams").get(0).path("width").asInt()).isEqualTo(720);
        assertThat(video.path("streams").get(0).path("height").asInt()).isEqualTo(1280);
        assertThat(transcoder.probe(outputs.video()).durationMs()).isBetween(2_900L, 3_200L);
        assertThat(codecs(streams(outputs.alarm()))).containsExactly("pcm_s16le");
        assertThat(streams(outputs.thumb()).path("streams").get(0).path("height").asInt()).isEqualTo(480);
    }

    @Test
    void aFileThatIsNotAVideoIsRejected() throws Exception {
        Path junk = Files.writeString(dir.resolve("junk.mp4"), "not a video");

        assertThatThrownBy(() -> transcoder.probe(junk))
                .isInstanceOf(TranscodeException.class)
                .hasMessage("We couldn't read that file. Upload a video or an audio file.");
    }

    private Path generate(String name, String size, boolean withSound, int seconds) throws Exception {
        Path out = dir.resolve(name);
        List<String> command = new ArrayList<>(List.of("ffmpeg", "-v", "error", "-f", "lavfi", "-i",
                "testsrc=size=" + size + ":rate=30:duration=" + seconds));
        if (withSound) {
            command.addAll(List.of("-f", "lavfi", "-i", "sine=frequency=440:duration=" + seconds));
        }
        command.addAll(List.of("-c:v", "libx264", "-pix_fmt", "yuv420p", out.toString()));
        assertThat(new ProcessBuilder(command).inheritIO().start().waitFor()).isZero();
        return out;
    }

    private JsonNode streams(Path file) throws Exception {
        Process process = new ProcessBuilder("ffprobe", "-v", "error", "-print_format", "json", "-show_streams", "-show_format",
                file.toString()).start();
        String output = new String(process.getInputStream().readAllBytes());
        assertThat(process.waitFor()).isZero();
        return json.readTree(output);
    }

    private static List<String> codecs(JsonNode probe) {
        List<String> codecs = new ArrayList<>();
        probe.path("streams").forEach(stream -> codecs.add(stream.path("codec_name").asString()));
        return codecs;
    }

    private static boolean installed(String command) {
        try {
            return new ProcessBuilder(command, "-version").redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD).start().waitFor() == 0;
        } catch (IOException | InterruptedException e) {
            return false;
        }
    }
}
