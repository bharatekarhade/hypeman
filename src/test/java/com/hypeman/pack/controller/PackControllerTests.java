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
import com.hypeman.pack.model.ClipStatus;
import com.hypeman.pack.model.Pack;
import com.hypeman.pack.repository.ClipRepository;
import com.hypeman.pack.repository.PackDownloadRepository;
import com.hypeman.pack.service.PackService;
import com.hypeman.user.model.User;
import com.hypeman.user.repository.UserRepository;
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
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * The public catalog, with no sign-in, and downloads, which need it. S3 and ffmpeg are mocked: a download link is the key
 * on a fake host.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
class PackControllerTests {

    @Autowired
    MockMvcTester mvc;

    @Autowired
    PackService service;

    @Autowired
    ClipRepository clips;

    @Autowired
    PackDownloadRepository downloads;

    @Autowired
    UserRepository users;

    @Autowired
    TokenService tokens;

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
    void theCatalogListsPublishedPacksWithTheirClipsAndNoDrafts() throws Exception {
        Pack published = publishedPack();
        Pack draft = service.createDefaultPack("Draft " + word(), "Not yet", false);

        MvcTestResult result = mvc.get().uri("/v1/packs").exchange();

        assertThat(result).hasStatusOk();
        String pack = "$[?(@.id == '" + published.getId() + "')]";
        assertThat(this.<List<String>>read(result, pack + ".slug")).containsExactly(published.getSlug());
        assertThat(this.<List<Boolean>>read(result, pack + ".isFree")).containsExactly(true);
        assertThat(this.<List<Boolean>>read(result, pack + ".isExplicit")).containsExactly(false);
        assertThat(this.<List<String>>read(result, pack + ".clips[*].role")).containsExactly("START", "REMINDER", "NAG", "CONGRATS");
        assertThat(this.<List<String>>read(result, pack + ".clips[0].caption")).containsExactly("Line for START");
        assertThat(this.<List<String>>read(result, "$[*].id")).doesNotContain(draft.getId().toString());
    }

    @Test
    void theStoreHasFeaturedAndCommunityShelvesWithWhoMadeEachPack() throws Exception {
        Pack featured = publishedPack();
        Pack community = communityPack("Sam");

        MvcTestResult all = mvc.get().uri("/v1/packs").exchange();
        MvcTestResult featuredShelf = mvc.get().uri("/v1/packs?section=featured").exchange();
        MvcTestResult communityShelf = mvc.get().uri("/v1/packs?section=community").exchange();

        assertThat(this.<List<String>>read(all, "$[?(@.id == '" + community.getId() + "')].ownerName")).containsExactly("Sam");
        assertThat(this.<List<Boolean>>read(all, "$[?(@.id == '" + community.getId() + "')].featured")).containsExactly(false);
        assertThat(this.<List<String>>read(all, "$[?(@.id == '" + featured.getId() + "')].ownerName")).containsExactly("Hypeman");
        assertThat(this.<List<Boolean>>read(all, "$[?(@.id == '" + featured.getId() + "')].featured")).containsExactly(true);
        assertThat(this.<List<String>>read(featuredShelf, "$[*].id")).contains(featured.getId().toString())
                .doesNotContain(community.getId().toString());
        assertThat(this.<List<String>>read(communityShelf, "$[*].id")).contains(community.getId().toString())
                .doesNotContain(featured.getId().toString());
        assertThat(this.<List<Boolean>>read(communityShelf, "$[*].featured")).doesNotContain(true);
        assertError(mvc.get().uri("/v1/packs?section=popular").exchange(), HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_FAILED");
    }

    @Test
    void someoneDoesntSeePacksFromPeopleTheyBlocked() throws Exception {
        Pack pack = communityPack("Troll");
        UUID me = users.save(new User()).getId();
        String bearer = "Bearer " + tokens.signIn(me, UUID.randomUUID()).accessToken();
        jdbc.update("INSERT INTO blocks (blocker_id, blocked_id) VALUES (?, ?)", me, pack.getOwnerUserId());

        MvcTestResult mine = mvc.get().uri("/v1/packs").header("Authorization", bearer).exchange();
        MvcTestResult anyone = mvc.get().uri("/v1/packs").exchange();

        assertThat(this.<List<String>>read(mine, "$[*].id")).doesNotContain(pack.getId().toString());
        assertThat(this.<List<String>>read(anyone, "$[*].id")).contains(pack.getId().toString());
    }

    @Test
    void threeSignedInPeopleReportingHideACommunityPackButSignedOutReportsDont() throws Exception {
        Pack pack = communityPack("Sam");
        Pack hypemans = publishedPack();
        for (int i = 0; i < 3; i++) {
            assertThat(report(pack, null, "SPAM")).hasStatus(HttpStatus.ACCEPTED);
        }
        assertThat(storeIds()).as("signed-out reports don't hide it").contains(pack.getId().toString());

        String first = bearerOfNewUser();
        report(pack, first, "OFFENSIVE");
        report(pack, first, "OFFENSIVE");
        report(pack, bearerOfNewUser(), "COPYRIGHT");
        assertThat(storeIds()).as("one person reporting twice counts once").contains(pack.getId().toString());

        report(pack, bearerOfNewUser(), "CHILD_SAFETY");
        for (int i = 0; i < 3; i++) {
            report(hypemans, bearerOfNewUser(), "OTHER");
        }

        assertThat(storeIds()).doesNotContain(pack.getId().toString()).contains(hypemans.getId().toString());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pack_reports WHERE pack_id = ?", Integer.class, pack.getId())).isEqualTo(6);
    }

    @Test
    void aReportNeedsAReasonAndAPackInTheStore() throws Exception {
        Pack live = publishedPack();
        Pack draft = service.createDefaultPack("Draft " + word(), "Not yet", false);

        assertError(report(live, null, "BORING"), HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_FAILED");
        assertError(mvc.post().uri("/v1/packs/{id}/report", live.getId()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\": \"SPAM\", \"note\": \"" + "x".repeat(501) + "\"}").exchange(),
                HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_FAILED");
        assertError(report(draft, null, "SPAM"), HttpStatus.NOT_FOUND, "PACK_NOT_FOUND");
    }

    @Test
    void signedOutReportsOnOnePackAreLimitedEachHour() throws Exception {
        Pack pack = communityPack("Sam");
        for (int i = 0; i < 30; i++) {
            jdbc.update("INSERT INTO pack_reports (id, pack_id, reason) VALUES (?, ?, 'SPAM')", UUID.randomUUID(), pack.getId());
        }

        assertError(report(pack, null, "SPAM"), HttpStatus.TOO_MANY_REQUESTS, "LIMIT_REACHED");
        assertThat(report(pack, bearerOfNewUser(), "SPAM")).as("signed in still works").hasStatus(HttpStatus.ACCEPTED);
    }

    @Test
    void someoneBlocksAndUnblocksThePersonBehindAPack() throws Exception {
        Pack pack = communityPack("Troll");
        String me = bearerOfNewUser();

        assertThat(block(me, pack)).hasStatus(HttpStatus.NO_CONTENT);
        assertThat(block(me, pack)).as("again changes nothing").hasStatus(HttpStatus.NO_CONTENT);
        MvcTestResult list = mvc.get().uri("/v1/me/blocks").header("Authorization", me).exchange();
        assertThat(this.<List<String>>read(list, "$[*].name")).containsExactly("Troll");
        assertThat(this.<List<String>>read(list, "$[*].packId")).containsExactly(pack.getId().toString());
        assertThat(list.getResponse().getContentAsString()).doesNotContain(pack.getOwnerUserId().toString());
        assertThat(storeIds(me)).doesNotContain(pack.getId().toString());

        assertThat(mvc.delete().uri("/v1/me/blocks/{id}", pack.getId()).header("Authorization", me).exchange())
                .hasStatus(HttpStatus.NO_CONTENT);

        assertThat(storeIds(me)).contains(pack.getId().toString());
    }

    @Test
    void hypemanAndYourselfCantBeBlocked() throws Exception {
        Pack hypemans = publishedPack();
        UUID owner = users.save(new User()).getId();
        Pack mine = service.createPack(owner, "Mine " + word(), "Mine", false);
        String ownerBearer = "Bearer " + tokens.signIn(owner, UUID.randomUUID()).accessToken();

        assertError(block(bearerOfNewUser(), hypemans), HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_FAILED");
        assertError(block(ownerBearer, mine), HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_FAILED");
        assertError(mvc.get().uri("/v1/me/blocks").exchange(), HttpStatus.UNAUTHORIZED, "UNAUTHORIZED");
    }

    @Test
    void theCatalogLeavesOutStoragePaths() throws Exception {
        publishedPack();

        String body = mvc.get().uri("/v1/packs").exchange().getResponse().getContentAsString();

        assertThat(body).doesNotContain("packs/").doesNotContain("Key");
    }

    @Test
    void aFreePackPreviewsEveryClipSignedOut() throws Exception {
        Pack pack = publishedPack();

        MvcTestResult result = mvc.get().uri("/v1/packs/{id}/preview", pack.getId()).exchange();

        assertThat(result).hasStatusOk();
        assertThat(this.<List<String>>read(result, "$.clips[*].role")).containsExactly("START", "REMINDER", "NAG", "CONGRATS");
        assertThat(this.<List<String>>read(result, "$.clips[*].caption")).first().isEqualTo("Line for START");
        assertThat(this.<List<String>>read(result, "$.clips[*].thumbUrl"))
                .hasSize(4)
                .allMatch(url -> url.matches("https://s3\\.test/packs/" + pack.getId() + "/[a-z]+/thumb-.+\\.jpg\\?signed"));
        assertThat(this.<List<String>>read(result, "$.clips[*].videoUrl"))
                .hasSize(4)
                .allMatch(url -> url.matches("https://s3\\.test/packs/" + pack.getId() + "/[a-z]+/video-.+\\.mp4\\?signed"));
    }

    @Test
    void aPaidPackPreviewsOnlyItsStartClip() throws Exception {
        Pack pack = publishedPack("com.hypeman.pack.preview" + word());

        MvcTestResult result = mvc.get().uri("/v1/packs/{id}/preview", pack.getId()).exchange();

        assertThat(result).hasStatusOk();
        assertThat(this.<List<String>>read(result, "$.clips[*].thumbUrl")).hasSize(4);
        assertThat(this.<String>read(result, "$.clips[0].videoUrl")).contains("/start/video-");
        assertThat(this.<List<Object>>read(result, "$.clips[1:].videoUrl")).containsOnlyNulls();
    }

    @Test
    void aPreviewIsNotADownload() throws Exception {
        Pack pack = publishedPack();

        mvc.get().uri("/v1/packs/{id}/preview", pack.getId()).exchange();

        assertThat(downloads.findAll()).noneMatch(download -> download.getPackId().equals(pack.getId()));
    }

    @Test
    void onlyPacksInTheStoreHaveAPreview() throws Exception {
        Pack draft = service.createDefaultPack("Draft " + word(), "Not yet", false);
        Pack pulled = service.remove(publishedPack().getId());

        for (UUID packId : List.of(draft.getId(), pulled.getId(), UUID.randomUUID())) {
            assertError(mvc.get().uri("/v1/packs/{id}/preview", packId).exchange(), HttpStatus.NOT_FOUND, "PACK_NOT_FOUND");
        }
    }

    @Test
    void mediaGivesASignedVideoLinkPerClip() throws Exception {
        Pack pack = publishedPack();

        MvcTestResult result = media(pack.getId());

        assertThat(result).hasStatusOk();
        assertThat(this.<List<String>>read(result, "$.clips[*].role")).containsExactly("START", "REMINDER", "NAG", "CONGRATS");
        assertThat(this.<List<String>>read(result, "$.clips[*].videoUrl"))
                .hasSize(4)
                .allMatch(url -> url.startsWith("https://s3.test/packs/" + pack.getId() + "/") && url.endsWith("?signed"));
        assertThat(this.<List<String>>read(result, "$.clips[*].alarmUrl"))
                .hasSize(4)
                .allMatch(url -> url.matches("https://s3\\.test/packs/" + pack.getId() + "/[a-z]+/alarm-.+\\.caf\\?signed"));
    }

    @Test
    void eachDownloadIsCounted() throws Exception {
        Pack pack = publishedPack();

        media(pack.getId());
        media(pack.getId());

        assertThat(downloads.countByPackId(pack.getId())).isEqualTo(2);
    }

    @Test
    void anUpdateOfAnEditedPackIsNotCounted() throws Exception {
        Pack pack = publishedPack();

        MvcTestResult result = mvc.post().uri("/v1/packs/{id}/media", pack.getId())
                .contentType(MediaType.APPLICATION_JSON).content("""
                        {"update": true}""").exchange();

        assertThat(result).hasStatusOk();
        assertThat(this.<List<String>>read(result, "$.clips[*].videoUrl")).hasSize(4);
        assertThat(downloads.findAll()).noneMatch(download -> download.getPackId().equals(pack.getId()));
    }

    @Test
    void aRefusedDownloadIsNotCounted() throws Exception {
        Pack draft = service.createDefaultPack("Draft " + word(), "Not yet", false);

        media(draft.getId());

        assertThat(downloads.countByPackId(draft.getId())).isZero();
    }

    @Test
    void mediaForAFreePackNeedsNoSignIn() throws Exception {
        Pack pack = publishedPack();

        assertThat(mvc.post().uri("/v1/packs/{id}/media", pack.getId()).exchange()).hasStatusOk();
    }

    @Test
    void aSignedOutDownloadCountsAsADownloadButNotAPerson() throws Exception {
        Pack pack = publishedPack();

        mvc.post().uri("/v1/packs/{id}/media", pack.getId()).exchange();
        media(pack.getId());

        assertThat(downloads.countByPackId(pack.getId())).isEqualTo(2);
        assertThat(service.downloadStats(null)).filteredOn(entry -> entry.pack().getId().equals(pack.getId()))
                .singleElement().satisfies(entry -> assertThat(entry.stats().people()).isEqualTo(1));
    }

    @Test
    void aBadTokenIsStillTurnedAwayFromAFreePack() throws Exception {
        Pack pack = publishedPack();

        assertError(mvc.post().uri("/v1/packs/{id}/media", pack.getId()).header("Authorization", "Bearer not-a-token").exchange(),
                HttpStatus.UNAUTHORIZED, "UNAUTHORIZED");
    }

    @Test
    void aPulledFreePackDoesNotDownloadSignedOut() throws Exception {
        Pack pack = service.remove(publishedPack().getId());

        assertError(mvc.post().uri("/v1/packs/{id}/media", pack.getId()).exchange(), HttpStatus.NOT_FOUND, "PACK_NOT_FOUND");
    }

    @Test
    void mediaForADraftPackLooksLikeNoPackAtAll() throws Exception {
        Pack draft = service.createDefaultPack("Draft " + word(), "Not yet", false);

        assertError(media(draft.getId()), HttpStatus.NOT_FOUND, "PACK_NOT_FOUND");
    }

    @Test
    void mediaForAPackThatDoesNotExistIs404() throws Exception {
        assertError(media(UUID.randomUUID()), HttpStatus.NOT_FOUND, "PACK_NOT_FOUND");
    }

    @Test
    void otherPackEndpointsStillNeedSignIn() throws Exception {
        assertError(mvc.post().uri("/v1/packs").exchange(), HttpStatus.UNAUTHORIZED, "UNAUTHORIZED");
        assertError(mvc.get().uri("/v1/packs/{id}/media", UUID.randomUUID()).exchange(), HttpStatus.UNAUTHORIZED, "UNAUTHORIZED");
    }

    private Pack publishedPack() {
        return publishedPack(null);
    }

    /** @param productId the App Store product for a paid pack; null for a free one */
    private Pack publishedPack(String productId) {
        Pack pack = service.createDefaultPack("Coach " + word(), "Yells at you", false, productId);
        for (ClipRole role : ClipRole.values()) {
            UUID clipId = service.requestClipUpload(pack.getId(), Pack.HYPEMAN, role, "Line for " + role, "video/mp4", 4_200_000).clipId();
            service.completeClipUpload(clipId, Pack.HYPEMAN);
            await().atMost(Duration.ofSeconds(10)).until(() -> clips.findById(clipId).orElseThrow().getStatus() == ClipStatus.READY);
        }
        return service.publish(pack.getId());
    }

    private MvcTestResult report(Pack pack, String bearer, String reason) {
        var request = mvc.post().uri("/v1/packs/{id}/report", pack.getId()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\": \"" + reason + "\"}");
        return (bearer == null ? request : request.header("Authorization", bearer)).exchange();
    }

    private MvcTestResult block(String bearer, Pack pack) {
        return mvc.post().uri("/v1/me/blocks").header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                .content("{\"packId\": \"" + pack.getId() + "\"}").exchange();
    }

    private List<String> storeIds() throws Exception {
        return read(mvc.get().uri("/v1/packs").exchange(), "$[*].id");
    }

    private List<String> storeIds(String bearer) throws Exception {
        return read(mvc.get().uri("/v1/packs").header("Authorization", bearer).exchange(), "$[*].id");
    }

    private String bearerOfNewUser() {
        return "Bearer " + tokens.signIn(users.save(new User()).getId(), UUID.randomUUID()).accessToken();
    }

    /** A user's pack, submitted under that name and then approved (set live directly until approval exists). */
    private Pack communityPack(String name) {
        UUID owner = users.save(new User()).getId();
        Pack pack = service.createPack(owner, "Community " + word(), "Made by a user", false);
        for (ClipRole role : ClipRole.values()) {
            UUID clipId = service.requestClipUpload(pack.getId(), owner, role, "Line for " + role, "video/mp4", 4_200_000).clipId();
            service.completeClipUpload(clipId, owner);
            await().atMost(Duration.ofSeconds(10)).until(() -> clips.findById(clipId).orElseThrow().getStatus() == ClipStatus.READY);
        }
        service.submit(pack.getId(), owner, name, true);
        jdbc.update("UPDATE packs SET status = 'PUBLISHED' WHERE id = ?", pack.getId());
        return service.pack(pack.getId()).pack();
    }

    /** As a new signed-in user. */
    private MvcTestResult media(UUID packId) {
        UUID user = users.save(new User()).getId();
        String token = tokens.signIn(user, UUID.randomUUID()).accessToken();
        return mvc.post().uri("/v1/packs/{id}/media", packId).header("Authorization", "Bearer " + token).exchange();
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
