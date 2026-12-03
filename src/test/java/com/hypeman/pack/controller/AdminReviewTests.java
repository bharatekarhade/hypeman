package com.hypeman.pack.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.hypeman.TestcontainersConfiguration;
import com.hypeman.auth.config.AdminProperties;
import com.hypeman.auth.service.TokenService;
import com.hypeman.media.service.ClipTranscoder;
import com.hypeman.media.service.ClipTranscoder.Outputs;
import com.hypeman.media.service.ClipTranscoder.Probe;
import com.hypeman.media.service.MediaStorage;
import com.hypeman.media.service.MediaStorage.PresignedUpload;
import com.hypeman.pack.model.ClipRole;
import com.hypeman.pack.model.ClipStatus;
import com.hypeman.pack.model.Pack;
import com.hypeman.pack.repository.ClipRepository;
import com.hypeman.pack.service.PackService;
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
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** Reviewing community packs and handling reports, over HTTP with the admin token. S3 and ffmpeg are mocked. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
class AdminReviewTests {

    @Autowired
    MockMvcTester mvc;

    @Autowired
    AdminProperties admin;

    @Autowired
    PackService service;

    @Autowired
    ClipRepository clips;

    @Autowired
    UserRepository users;

    @Autowired
    TokenService tokens;

    @Autowired
    UserService userService;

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
    void aSubmittedPackIsApprovedAsWatchedIntoTheStore() throws Exception {
        Pack pack = submittedPack("Sam");
        MvcTestResult queue = admin(mvc.get().uri("/v1/admin/review"));
        int version = this.<List<Integer>>read(queue, "$[?(@.id == '" + pack.getId() + "')].contentVersion").getFirst();

        assertThat(this.<List<String>>read(queue, "$[?(@.id == '" + pack.getId() + "')].ownerName")).containsExactly("Sam");
        assertThat(this.<List<String>>read(queue, "$[?(@.id == '" + pack.getId() + "')].clips[*].videoUrl"))
                .as("the reviewer can watch every clip").hasSize(4).doesNotContainNull();
        assertError(approve(pack, version + 1), HttpStatus.CONFLICT, "PACK_CHANGED");

        MvcTestResult approved = approve(pack, version);

        assertThat(approved).hasStatusOk();
        assertThat(this.<String>read(approved, "$.status")).isEqualTo("PUBLISHED");
        assertThat(this.<List<String>>read(mvc.get().uri("/v1/packs?section=community").exchange(), "$[*].id"))
                .contains(pack.getId().toString());
        assertThat(jdbc.queryForObject("SELECT reviewed_version FROM packs WHERE id = ?", Integer.class, pack.getId())).isEqualTo(version);
        assertThat(audited("pack.approve", pack)).isTrue();
        assertError(approve(pack, version), HttpStatus.CONFLICT, "PACK_NOT_IN_REVIEW");
    }

    @Test
    void aRejectedPackGoesBackToItsOwnerWithTheReason() throws Exception {
        Pack pack = submittedPack("Sam");

        MvcTestResult rejected = admin(mvc.post().uri("/v1/admin/packs/{id}/reject", pack.getId()), """
                {"reason": "Background music: use a clip without it"}""");

        assertThat(rejected).hasStatusOk();
        assertThat(this.<String>read(rejected, "$.status")).isEqualTo("REJECTED");
        MvcTestResult mine = mvc.get().uri("/v1/me/packs/{id}", pack.getId()).header(HttpHeaders.AUTHORIZATION, bearerOf(pack)).exchange();
        assertThat(this.<String>read(mine, "$.rejectionReason")).isEqualTo("Background music: use a clip without it");
        assertError(admin(mvc.post().uri("/v1/admin/packs/{id}/reject", pack.getId()), """
                {"reason": " "}"""), HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_FAILED");
    }

    @Test
    void aCommunityPackCantBePublishedAroundReview() throws Exception {
        Pack pack = submittedPack("Sam");

        assertError(admin(mvc.post().uri("/v1/admin/packs/{id}/publish", pack.getId())), HttpStatus.CONFLICT, "PACK_NOT_EDITABLE");
    }

    @Test
    void aTakedownClosesReportsAndThreeStrikesStopSubmitting() throws Exception {
        UUID owner = users.save(new User()).getId();
        for (int i = 0; i < 3; i++) {
            Pack pack = livePack(owner, "Troll");
            jdbc.update("INSERT INTO pack_reports (id, pack_id, reason) VALUES (?, ?, 'OFFENSIVE')", UUID.randomUUID(), pack.getId());

            MvcTestResult down = admin(mvc.post().uri("/v1/admin/packs/{id}/takedown", pack.getId()), """
                    {"reason": "Slurs", "strike": true}""");

            assertThat(down).hasStatusOk();
            assertThat(this.<String>read(down, "$.status")).isEqualTo("REMOVED");
            assertThat(this.<String>read(down, "$.takenDownAt")).isNotNull();
            assertThat(jdbc.queryForObject("SELECT status FROM pack_reports WHERE pack_id = ?", String.class, pack.getId()))
                    .isEqualTo("ACTIONED");
            assertError(admin(mvc.post().uri("/v1/admin/packs/{id}/takedown", pack.getId()), """
                    {"reason": "Again", "strike": true}"""), HttpStatus.CONFLICT, "ALREADY_TAKEN_DOWN");
        }

        User struck = users.findById(owner).orElseThrow();
        assertThat(struck.getStrikes()).isEqualTo(3);
        assertThat(struck.isSubmitBanned()).isTrue();
    }

    @Test
    void reportsComeGroupedByPackAndDismissingThemBringsAHiddenPackBack() throws Exception {
        Pack pack = livePack(users.save(new User()).getId(), "Sam");
        for (int i = 0; i < 3; i++) {
            jdbc.update("INSERT INTO pack_reports (id, pack_id, reporter_user_id, reason, note) VALUES (?, ?, ?, 'SPAM', 'Ads')",
                    UUID.randomUUID(), pack.getId(), users.save(new User()).getId());
        }
        jdbc.update("INSERT INTO pack_reports (id, pack_id, reason) VALUES (?, ?, 'OTHER')", UUID.randomUUID(), pack.getId());
        assertThat(storeIds()).doesNotContain(pack.getId().toString());

        MvcTestResult reports = admin(mvc.get().uri("/v1/admin/reports"));
        String entry = "$[?(@.packId == '" + pack.getId() + "')]";
        assertThat(this.<List<Boolean>>read(reports, entry + ".hidden")).containsExactly(true);
        assertThat(this.<List<List<Object>>>read(reports, entry + ".reports").getFirst()).hasSize(4);
        assertThat(this.<List<Boolean>>read(reports, entry + ".reports[*].signedIn")).containsOnly(true, false);

        MvcTestResult dismissed = admin(mvc.post().uri("/v1/admin/packs/{id}/reports/dismiss", pack.getId()));

        assertThat(this.<Integer>read(dismissed, "$.dismissed")).isEqualTo(4);
        assertThat(storeIds()).contains(pack.getId().toString());
        assertThat(this.<List<String>>read(admin(mvc.get().uri("/v1/admin/reports")), "$[*].packId")).doesNotContain(pack.getId().toString());
    }

    @Test
    void deletingAnAccountTakesItsPacksDownEverywhere() throws Exception {
        UUID owner = users.save(new User()).getId();
        Pack draft = service.createPack(owner, "Draft " + UUID.randomUUID().toString().substring(0, 8), "Unseen", false);
        Pack waiting = submittedPackOf(owner);
        Pack live = livePack(owner, "Sam");
        Pack pulled = livePack(owner, "Sam");
        service.removeOwnPack(pulled.getId(), owner);
        jdbc.update("INSERT INTO pack_reports (id, pack_id, reason) VALUES (?, ?, 'SPAM')", UUID.randomUUID(), live.getId());

        userService.delete(owner, null);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM packs WHERE id IN (?, ?)", Integer.class, draft.getId(), waiting.getId()))
                .as("packs nobody saw are deleted").isZero();
        for (Pack pack : List.of(live, pulled)) {
            assertThat(jdbc.queryForObject("SELECT status FROM packs WHERE id = ?", String.class, pack.getId())).isEqualTo("REMOVED");
            assertThat(jdbc.queryForObject("SELECT taken_down_at IS NOT NULL AND owner_user_id IS NULL FROM packs WHERE id = ?",
                    Boolean.class, pack.getId())).as("taken down, and no longer linked to the account").isTrue();
        }
        assertThat(jdbc.queryForObject("SELECT status FROM pack_reports WHERE pack_id = ?", String.class, live.getId())).isEqualTo("ACTIONED");
        MvcTestResult check = mvc.post().uri("/v1/packs/taken-down").contentType(MediaType.APPLICATION_JSON)
                .content("{\"packIds\": [\"" + live.getId() + "\", \"" + pulled.getId() + "\"]}").exchange();
        assertThat(this.<List<String>>read(check, "$.takenDown")).containsExactlyInAnyOrder(live.getId().toString(), pulled.getId().toString());
    }

    @Test
    void aPhoneLearnsWhichOfItsPacksWereTakenDown() throws Exception {
        Pack fine = livePack(users.save(new User()).getId(), "Fine");
        Pack bad = livePack(users.save(new User()).getId(), "Bad");
        Pack pulledByOwner = livePack(users.save(new User()).getId(), "Pulled");
        service.removeOwnPack(pulledByOwner.getId(), pulledByOwner.getOwnerUserId());
        admin(mvc.post().uri("/v1/admin/packs/{id}/takedown", bad.getId()), """
                {"reason": "Copyright", "strike": false}""");

        MvcTestResult check = mvc.post().uri("/v1/packs/taken-down").contentType(MediaType.APPLICATION_JSON)
                .content("{\"packIds\": [\"%s\", \"%s\", \"%s\", \"%s\"]}".formatted(fine.getId(), bad.getId(),
                        pulledByOwner.getId(), UUID.randomUUID())).exchange();

        assertThat(check).hasStatusOk();
        assertThat(this.<List<String>>read(check, "$.takenDown")).as("an owner's own removal stays on phones")
                .containsExactly(bad.getId().toString());
        String tooMany = "{\"packIds\": [" + String.join(",", java.util.Collections.nCopies(201, "\"" + UUID.randomUUID() + "\"")) + "]}";
        assertError(mvc.post().uri("/v1/packs/taken-down").contentType(MediaType.APPLICATION_JSON).content(tooMany).exchange(),
                HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_FAILED");
    }

    @Test
    void aStrikeByHandAndTheTokenIsNeeded() throws Exception {
        UUID user = users.save(new User()).getId();

        MvcTestResult struck = admin(mvc.post().uri("/v1/admin/users/{id}/strike", user), """
                {"reason": "Spam in pack names"}""");

        assertThat(this.<Integer>read(struck, "$.strikes")).isEqualTo(1);
        for (String uri : List.of("/v1/admin/review", "/v1/admin/reports")) {
            assertError(mvc.get().uri(uri).exchange(), HttpStatus.UNAUTHORIZED, "UNAUTHORIZED");
        }
        assertError(mvc.post().uri("/v1/admin/packs/{id}/approve", UUID.randomUUID()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"contentVersion\": 1}").exchange(), HttpStatus.UNAUTHORIZED, "UNAUTHORIZED");
    }

    private Pack submittedPack(String name) {
        return submittedPackOf(users.save(new User()).getId(), name);
    }

    private Pack submittedPackOf(UUID owner) {
        return submittedPackOf(owner, "Sam");
    }

    private Pack submittedPackOf(UUID owner, String name) {
        Pack pack = readyPack(owner);
        service.submit(pack.getId(), owner, name, true);
        return service.pack(pack.getId()).pack();
    }

    private Pack livePack(UUID owner, String name) {
        Pack pack = readyPack(owner);
        service.submit(pack.getId(), owner, name, true);
        return service.approve(pack.getId(), service.pack(pack.getId()).pack().getContentVersion());
    }

    private Pack readyPack(UUID owner) {
        Pack pack = service.createPack(owner, "Pack " + UUID.randomUUID().toString().substring(0, 8), "Yells", false);
        for (ClipRole role : ClipRole.values()) {
            UUID clipId = service.requestClipUpload(pack.getId(), owner, role, "Line for " + role, "video/mp4", 4_200_000).clipId();
            service.completeClipUpload(clipId, owner);
            await().atMost(Duration.ofSeconds(10)).until(() -> clips.findById(clipId).orElseThrow().getStatus() == ClipStatus.READY);
        }
        return pack;
    }

    private MvcTestResult approve(Pack pack, int version) {
        return admin(mvc.post().uri("/v1/admin/packs/{id}/approve", pack.getId()), "{\"contentVersion\": " + version + "}");
    }

    private MvcTestResult admin(MockMvcTester.MockMvcRequestBuilder request) {
        return request.header(HttpHeaders.AUTHORIZATION, "Bearer " + admin.token()).exchange();
    }

    private MvcTestResult admin(MockMvcTester.MockMvcRequestBuilder request, String json) {
        return request.header(HttpHeaders.AUTHORIZATION, "Bearer " + admin.token()).contentType(MediaType.APPLICATION_JSON)
                .content(json).exchange();
    }

    private String bearerOf(Pack pack) {
        return "Bearer " + tokens.signIn(pack.getOwnerUserId(), UUID.randomUUID()).accessToken();
    }

    private List<String> storeIds() throws Exception {
        return read(mvc.get().uri("/v1/packs").exchange(), "$[*].id");
    }

    private boolean audited(String action, Pack pack) {
        return jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE action = ? AND target = ?", Integer.class,
                action, "pack:" + pack.getId()) > 0;
    }

    private <T> T read(MvcTestResult result, String path) throws Exception {
        return JsonPath.read(result.getResponse().getContentAsString(), path);
    }

    private void assertError(MvcTestResult result, HttpStatus status, String code) throws Exception {
        assertThat(result).hasStatus(status);
        assertThat(this.<String>read(result, "$.code")).isEqualTo(code);
    }
}
