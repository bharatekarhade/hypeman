package com.hypeman.pack.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.hypeman.TestcontainersConfiguration;
import com.hypeman.auth.service.TokenService;
import com.hypeman.media.service.ClipTranscoder;
import com.hypeman.media.service.ClipTranscoder.Outputs;
import com.hypeman.media.service.ClipTranscoder.Probe;
import com.hypeman.media.service.MediaStorage;
import com.hypeman.media.service.MediaStorage.PresignedUpload;
import com.hypeman.pack.model.ClipRole;
import com.hypeman.pack.repository.PackRepository;
import com.hypeman.user.model.User;
import com.hypeman.user.repository.UserRepository;
import com.hypeman.user.service.UserService;
import com.jayway.jsonpath.JsonPath;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** A signed-in user making their own pack and sending it for review. S3 and ffmpeg are mocked. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
class MyPackControllerTests {

    @Autowired
    MockMvcTester mvc;

    @Autowired
    UserRepository users;

    @Autowired
    UserService userService;

    @Autowired
    TokenService tokens;

    @Autowired
    PackRepository packs;

    @Autowired
    JdbcTemplate jdbc;

    @MockitoBean
    MediaStorage media;

    @MockitoBean
    ClipTranscoder transcoder;

    @BeforeEach
    void fakeS3AndFfmpeg() {
        when(transcoder.probe(any())).thenReturn(new Probe(4_200, true, true));
        when(transcoder.transcode(any(), any(), anyLong(), anyLong(), any()))
                .thenReturn(new Outputs(Path.of("video.mp4"), Path.of("audio.m4a"), Path.of("alarm.caf"), Path.of("thumb.jpg")));
        when(media.presignUpload(anyString(), anyString(), anyLong())).thenAnswer(call ->
                new PresignedUpload(URI.create("https://s3.test/" + call.getArgument(0)), Map.of(), Instant.now()));
        when(media.presignDownload(anyString())).thenAnswer(call -> URI.create("https://s3.test/" + call.getArgument(0) + "?signed"));
        when(media.sizeOf(anyString())).thenReturn(4_200_000L);
    }

    @Test
    void aUserMakesAPackAndSendsItForReview() throws Exception {
        Person me = signedIn("Sam");
        String packId = read(me.post("/v1/me/packs", """
                {"title": "Gym %s", "description": "Lift it", "isExplicit": false}""".formatted(word())), "$.id");
        fillClips(me, packId);

        MvcTestResult early = me.post("/v1/me/packs/" + packId + "/submit", """
                {"termsAccepted": false}""");
        MvcTestResult submitted = me.post("/v1/me/packs/" + packId + "/submit", """
                {"termsAccepted": true}""");

        assertError(early, HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_FAILED");
        assertThat(submitted).hasStatusOk();
        assertThat(this.<String>read(submitted, "$.status")).isEqualTo("IN_REVIEW");
        assertThat(this.<String>read(submitted, "$.ownerName")).isEqualTo("Sam");
        assertThat(this.<String>read(submitted, "$.submittedAt")).isNotNull();
        assertThat(this.<List<String>>read(submitted, "$.clips[*].videoUrl")).hasSize(4);
        assertThat(packs.findById(UUID.fromString(packId)).orElseThrow().getTermsVersion()).isNotBlank();
        assertThat(this.<List<String>>read(mvc.get().uri("/v1/packs").exchange(), "$[*].id"))
                .as("not in the store until it's approved").doesNotContain(packId);
    }

    @Test
    void aPackInReviewCantChangeAndALaterRenameDoesntReachIt() throws Exception {
        Person me = signedIn("Sam");
        String packId = submittedPack(me);
        String clipId = this.<List<String>>read(me.get("/v1/me/packs/" + packId), "$.clips[*].id").getFirst();

        assertError(me.post("/v1/me/packs/" + packId + "/clips", """
                {"role": "NAG", "caption": "Swapped", "contentType": "video/mp4", "sizeBytes": 1000}"""), HttpStatus.CONFLICT, "PACK_NOT_EDITABLE");
        assertError(me.patch("/v1/me/packs/" + packId, """
                {"title": "Swapped", "description": "Swapped", "isExplicit": false}"""), HttpStatus.CONFLICT, "PACK_NOT_EDITABLE");
        assertError(me.patch("/v1/me/clips/" + clipId, """
                {"caption": "Swapped"}"""), HttpStatus.CONFLICT, "PACK_NOT_EDITABLE");
        assertError(me.post("/v1/me/packs/" + packId + "/submit", """
                {"termsAccepted": true}"""), HttpStatus.CONFLICT, "PACK_NOT_EDITABLE");

        userService.rename(me.id(), "Someone else");
        assertThat(this.<String>read(me.get("/v1/me/packs/" + packId), "$.ownerName")).isEqualTo("Sam");
    }

    @Test
    void submittingNeedsAName() throws Exception {
        Person nameless = signedIn(null);
        Person faker = signedIn("Hypeman Official");
        String first = draftWithClips(nameless);
        String second = draftWithClips(faker);

        assertError(nameless.post("/v1/me/packs/" + first + "/submit", """
                {"termsAccepted": true}"""), HttpStatus.UNPROCESSABLE_CONTENT, "NAME_REQUIRED");
        assertError(faker.post("/v1/me/packs/" + second + "/submit", """
                {"termsAccepted": true}"""), HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_FAILED");
    }

    @Test
    void submittingNeedsAllFourClipsReady() throws Exception {
        Person me = signedIn("Sam");
        String packId = read(me.post("/v1/me/packs", """
                {"title": "Half %s", "description": "Two clips", "isExplicit": false}""".formatted(word())), "$.id");

        assertError(me.post("/v1/me/packs/" + packId + "/submit", """
                {"termsAccepted": true}"""), HttpStatus.CONFLICT, "PACK_CLIPS_NOT_READY");
    }

    @Test
    void someoneElsesPackDoesntExistForMe() throws Exception {
        Person owner = signedIn("Owner");
        Person other = signedIn("Other");
        String packId = draftWithClips(owner);

        assertError(other.get("/v1/me/packs/" + packId), HttpStatus.NOT_FOUND, "PACK_NOT_FOUND");
        assertError(other.post("/v1/me/packs/" + packId + "/submit", """
                {"termsAccepted": true}"""), HttpStatus.NOT_FOUND, "PACK_NOT_FOUND");
        assertError(other.delete("/v1/me/packs/" + packId), HttpStatus.NOT_FOUND, "PACK_NOT_FOUND");
        assertThat(this.<List<String>>read(other.get("/v1/me/packs"), "$[*].id")).doesNotContain(packId);
        assertThat(this.<List<String>>read(owner.get("/v1/me/packs"), "$[*].id")).containsExactly(packId);
    }

    @Test
    void removingADraftDeletesIt() throws Exception {
        Person me = signedIn("Sam");
        String packId = draftWithClips(me);

        assertThat(me.delete("/v1/me/packs/" + packId)).hasStatus(HttpStatus.NO_CONTENT);

        assertError(me.get("/v1/me/packs/" + packId), HttpStatus.NOT_FOUND, "PACK_NOT_FOUND");
    }

    @Test
    void threeStrikesStopMakingPacksButNotTheAccount() throws Exception {
        Person me = signedIn("Sam");
        String packId = draftWithClips(me);
        jdbc.update("UPDATE users SET strikes = 3, submit_banned_at = now() WHERE id = ?", me.id());

        assertError(me.post("/v1/me/packs", """
                {"title": "Again", "description": "Yells", "isExplicit": false}"""), HttpStatus.FORBIDDEN, "SUBMIT_BANNED");
        assertError(me.post("/v1/me/packs/" + packId + "/submit", """
                {"termsAccepted": true}"""), HttpStatus.FORBIDDEN, "SUBMIT_BANNED");
        assertError(me.post("/v1/me/packs/" + packId + "/clips", """
                {"role": "NAG", "caption": "Up", "contentType": "video/mp4", "sizeBytes": 1000}"""), HttpStatus.FORBIDDEN, "SUBMIT_BANNED");
        assertThat(me.get("/v1/me/packs")).as("they still see their packs").hasStatusOk();
        assertThat(me.delete("/v1/me/packs/" + packId)).as("and can remove them").hasStatus(HttpStatus.NO_CONTENT);
    }

    @Test
    void everyMyPacksEndpointNeedsSignIn() throws Exception {
        assertError(mvc.get().uri("/v1/me/packs").exchange(), HttpStatus.UNAUTHORIZED, "UNAUTHORIZED");
        assertError(mvc.post().uri("/v1/me/packs").contentType(MediaType.APPLICATION_JSON).content("{}").exchange(),
                HttpStatus.UNAUTHORIZED, "UNAUTHORIZED");
    }

    private String submittedPack(Person me) throws Exception {
        String packId = draftWithClips(me);
        assertThat(me.post("/v1/me/packs/" + packId + "/submit", """
                {"termsAccepted": true}""")).hasStatusOk();
        return packId;
    }

    private String draftWithClips(Person me) throws Exception {
        String packId = read(me.post("/v1/me/packs", """
                {"title": "Pack %s", "description": "Yells", "isExplicit": false}""".formatted(word())), "$.id");
        fillClips(me, packId);
        return packId;
    }

    private void fillClips(Person me, String packId) throws Exception {
        for (ClipRole role : ClipRole.values()) {
            MvcTestResult upload = me.post("/v1/me/packs/" + packId + "/clips", """
                    {"role": "%s", "caption": "Line for %s", "contentType": "video/mp4", "sizeBytes": 4200000}""".formatted(role, role));
            assertThat(upload).hasStatusOk();
            assertThat(me.post("/v1/me/clips/" + read(upload, "$.clipId") + "/complete", null)).hasStatusOk();
        }
        await().atMost(Duration.ofSeconds(10)).until(() -> this.<List<String>>read(me.get("/v1/me/packs/" + packId), "$.clips[*].status"),
                statuses -> statuses.equals(List.of("READY", "READY", "READY", "READY")));
    }

    private Person signedIn(String name) {
        User user = users.save(new User());
        if (name != null) {
            userService.rename(user.getId(), name);
        }
        return new Person(user.getId(), "Bearer " + tokens.signIn(user.getId(), UUID.randomUUID()).accessToken());
    }

    /** A signed-in user and the requests they make. */
    private final class Person {
        private final UUID id;
        private final String bearer;

        Person(UUID id, String bearer) {
            this.id = id;
            this.bearer = bearer;
        }

        UUID id() {
            return id;
        }

        MvcTestResult get(String uri) {
            return mvc.get().uri(uri).header(HttpHeaders.AUTHORIZATION, bearer).exchange();
        }

        MvcTestResult delete(String uri) {
            return mvc.delete().uri(uri).header(HttpHeaders.AUTHORIZATION, bearer).exchange();
        }

        MvcTestResult post(String uri, String json) {
            var request = mvc.post().uri(uri).header(HttpHeaders.AUTHORIZATION, bearer);
            return json == null ? request.exchange() : request.contentType(MediaType.APPLICATION_JSON).content(json).exchange();
        }

        MvcTestResult patch(String uri, String json) {
            return mvc.patch().uri(uri).header(HttpHeaders.AUTHORIZATION, bearer).contentType(MediaType.APPLICATION_JSON)
                    .content(json).exchange();
        }
    }

    private static String word() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private <T> T read(MvcTestResult result, String path) throws Exception {
        return JsonPath.read(result.getResponse().getContentAsString(), path);
    }

    private void assertError(MvcTestResult result, HttpStatus status, String code) throws Exception {
        assertThat(result).hasStatus(status);
        assertThat(this.<String>read(result, "$.code")).isEqualTo(code);
    }
}
