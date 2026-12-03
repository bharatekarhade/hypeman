package com.hypeman;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.hypeman.auth.model.Device;
import com.hypeman.auth.model.RefreshToken;
import com.hypeman.auth.repository.DeviceRepository;
import com.hypeman.auth.repository.RefreshTokenRepository;
import com.hypeman.goal.model.Goal;
import com.hypeman.goal.model.GoalChange;
import com.hypeman.goal.repository.GoalRepository;
import com.hypeman.media.model.VideoEdits;
import com.hypeman.pack.model.Clip;
import com.hypeman.pack.model.ClipRole;
import com.hypeman.pack.model.ClipStatus;
import com.hypeman.pack.model.ClipTrim;
import com.hypeman.pack.model.Pack;
import com.hypeman.pack.model.PackDownload;
import com.hypeman.pack.model.PackStatus;
import com.hypeman.pack.repository.ClipRepository;
import com.hypeman.pack.repository.PackDownloadRepository;
import com.hypeman.pack.repository.PackRepository;
import com.hypeman.purchase.model.PackPurchase;
import com.hypeman.purchase.model.VerifiedTransaction;
import com.hypeman.purchase.repository.PackPurchaseRepository;
import com.hypeman.user.model.IdentityProvider;
import com.hypeman.user.model.User;
import com.hypeman.user.repository.UserIdentityRepository;
import com.hypeman.user.repository.UserRepository;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Checks the rules the schema enforces on its own, through the JPA repositories. Each step runs in its own transaction,
 * so the database's now() moves between them and every read comes from the database, not Hibernate's cache.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@ActiveProfiles("local")
class MigrationTests {

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    UserRepository users;

    @Autowired
    UserIdentityRepository identities;

    @Autowired
    DeviceRepository devices;

    @Autowired
    RefreshTokenRepository refreshTokens;

    @Autowired
    PackRepository packs;

    @Autowired
    ClipRepository clips;

    @Autowired
    PackPurchaseRepository purchases;

    @Autowired
    GoalRepository goals;

    @Autowired
    PackDownloadRepository downloads;

    @Autowired
    TransactionTemplate transaction;

    @Test
    void userUpdatedAtMovesOnUpdate() {
        UUID user = users.save(new User()).getId();
        Instant before = users.findById(user).orElseThrow().getUpdatedAt();

        transaction.executeWithoutResult(status -> users.findById(user).orElseThrow().rename("Sam"));

        assertThat(users.findById(user).orElseThrow().getUpdatedAt()).isAfter(before);
    }

    @Test
    void anAppleAccountBelongsToOneUser() {
        UUID first = users.save(new User()).getId();
        UUID second = users.save(new User()).getId();

        assertThat(insertIdentity(first, "001234.abcd")).isEqualTo(1);
        assertThat(insertIdentity(second, "001234.abcd")).as("same Apple account, another user").isZero();
    }

    @Test
    void deletingAUserRemovesTheirIdentitiesDevicesAndTokens() {
        UUID user = users.save(new User()).getId();
        insertIdentity(user, "001234." + user);
        UUID device = devices.save(new Device(UUID.randomUUID(), user, Instant.now())).getId();
        byte[] tokenHash = UUID.randomUUID().toString().getBytes();
        refreshTokens.save(new RefreshToken(user, device, tokenHash, Instant.now().plus(30, ChronoUnit.DAYS)));

        users.deleteById(user);

        assertThat(identities.findByUserIdOrderByProvider(user)).isEmpty();
        assertThat(devices.findById(device)).isEmpty();
        assertThat(refreshTokens.findByTokenHash(tokenHash)).isEmpty();
    }

    @Test
    void everyPackHasItsOwnClipPerRole() {
        UUID first = savePack();
        UUID second = savePack();
        clips.saveAndFlush(new Clip(first, ClipRole.START, "Get up. Do it. Now."));
        clips.saveAndFlush(new Clip(second, ClipRole.START, "Get up. Do it. Now."));

        assertThatThrownBy(() -> clips.saveAndFlush(new Clip(first, ClipRole.START, "Again?")))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void newPacksAndClipsStartAsDraftAndUploading() {
        UUID pack = savePack();
        UUID clip = clips.save(new Clip(pack, ClipRole.CONGRATS, "That's what I'm talking about.")).getId();

        assertThat(packs.findById(pack).orElseThrow().getStatus()).isEqualTo(PackStatus.DRAFT);
        assertThat(clips.findById(clip).orElseThrow().getStatus()).isEqualTo(ClipStatus.UPLOADING);
    }

    @Test
    void clipUpdatedAtMovesOnUpdate() {
        UUID clip = clips.save(new Clip(savePack(), ClipRole.NAG, "You snoozed again? Really?")).getId();
        Instant before = clips.findById(clip).orElseThrow().getUpdatedAt();

        transaction.executeWithoutResult(status -> clips.findById(clip).orElseThrow().uploadStarted("packs/a/nag/source.mp4"));

        assertThat(clips.findById(clip).orElseThrow().getUpdatedAt()).isAfter(before);
    }

    @Test
    void aClipKeepsItsTrim() {
        UUID clip = clips.save(new Clip(savePack(), ClipRole.START, "Go.")).getId();

        transaction.executeWithoutResult(status -> clips.findById(clip).orElseThrow()
                .uploadStarted("packs/a/start/source.mp4", new ClipTrim(12_000, 24_500)));

        assertThat(clips.findById(clip).orElseThrow().getTrim()).isEqualTo(new ClipTrim(12_000, 24_500));
    }

    @Test
    void aClipKeepsItsEditsAsJson() {
        UUID clip = clips.save(new Clip(savePack(), ClipRole.START, "Go.")).getId();
        VideoEdits edits = new VideoEdits(new VideoEdits.Crop(0.25, 0, 0.5, 1), 90, true, 1_500, 3.0);

        transaction.executeWithoutResult(status -> clips.findById(clip).orElseThrow()
                .uploadStarted("packs/a/start/source.mp4", null, edits));

        assertThat(clips.findById(clip).orElseThrow().getEdits()).isEqualTo(edits);
        Integer rotate = jdbc.queryForObject("SELECT (edits ->> 'rotate')::int FROM clips WHERE id = ?", Integer.class, clip);
        assertThat(rotate).as("stored as real JSON").isEqualTo(90);
    }

    @Test
    void aTrimMustEndAfterItStarts() {
        Clip clip = new Clip(savePack(), ClipRole.START, "Go.");
        clip.uploadStarted("packs/a/start/source.mp4", new ClipTrim(5_000, 5_000));

        assertThatThrownBy(() -> clips.saveAndFlush(clip)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void everyPackHasAnOwnerAndAdminPacksAreHypemans() {
        Pack pack = packs.findById(savePack()).orElseThrow();

        assertThat(pack.getOwnerUserId()).isEqualTo(Pack.HYPEMAN);
        assertThat(pack.getOwnerName()).isEqualTo("Hypeman");
        assertThat(users.findById(Pack.HYPEMAN)).as("Hypeman's account exists").isPresent();
        assertThatThrownBy(() -> jdbc.update("UPDATE packs SET owner_user_id = NULL WHERE id = ?", pack.getId()))
                .as("a pack can't lose its owner unless it's taken down").isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void aSignedInPersonReportsAPackOnceWhileItsOpen() {
        UUID pack = savePack();
        UUID reporter = users.save(new User()).getId();
        String report = "INSERT INTO pack_reports (id, pack_id, reporter_user_id, reason) VALUES (?, ?, ?, 'SPAM')";

        jdbc.update(report, UUID.randomUUID(), pack, reporter);
        jdbc.update(report, UUID.randomUUID(), pack, null);
        jdbc.update(report, UUID.randomUUID(), pack, null);

        assertThatThrownBy(() -> jdbc.update(report, UUID.randomUUID(), pack, reporter))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pack_reports WHERE pack_id = ?", Integer.class, pack))
                .as("signed-out reports aren't limited by the index").isEqualTo(3);
    }

    @Test
    void aNewAccountHasNoStrikes() {
        UUID user = users.save(new User()).getId();

        assertThat(jdbc.queryForObject("SELECT strikes FROM users WHERE id = ?", Integer.class, user)).isZero();
        assertThat(jdbc.queryForObject("SELECT submit_banned_at FROM users WHERE id = ?", java.time.Instant.class, user)).isNull();
    }

    @Test
    void deletingAPackRemovesItsClips() {
        UUID pack = savePack();
        clips.save(new Clip(pack, ClipRole.START, "Get up. Do it. Now."));
        clips.save(new Clip(pack, ClipRole.REMINDER, "It's time."));

        packs.deleteById(pack);

        assertThat(clips.findByPackIdOrderByRole(pack)).isEmpty();
    }

    @Test
    void aUserOwnsAPackOnce() {
        UUID user = users.save(new User()).getId();
        UUID pack = savePack();
        purchases.saveAndFlush(purchase(user, pack));

        assertThatThrownBy(() -> purchases.saveAndFlush(purchase(user, pack))).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void deletingAUserRemovesTheirPurchases() {
        UUID user = users.save(new User()).getId();
        UUID purchase = purchases.saveAndFlush(purchase(user, savePack())).getId();

        users.deleteById(user);

        assertThat(purchases.findById(purchase)).isEmpty();
    }

    @Test
    void anAccountHasEachGoalOnce() {
        UUID user = users.save(new User()).getId();
        UUID goalId = UUID.randomUUID();
        goals.saveAndFlush(goal(user, goalId));

        assertThatThrownBy(() -> goals.saveAndFlush(goal(user, goalId))).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void deletingAUserRemovesTheirGoals() {
        UUID user = users.save(new User()).getId();
        UUID goal = goals.saveAndFlush(goal(user, UUID.randomUUID())).getId();

        users.deleteById(user);

        assertThat(goals.findById(goal)).isEmpty();
    }

    @Test
    void deletingAUserKeepsTheirDownloadsWithoutThem() {
        UUID user = users.save(new User()).getId();
        UUID download = downloads.saveAndFlush(new PackDownload(UUID.randomUUID(), savePack(), user)).getId();

        users.deleteById(user);

        PackDownload kept = downloads.findById(download).orElseThrow();
        assertThat(kept.getUserId()).isNull();
        assertThat(kept.getDownloadedAt()).isNotNull();
    }

    @Test
    void deletingAPackRemovesItsDownloads() {
        UUID pack = savePack();
        UUID download = downloads.saveAndFlush(new PackDownload(UUID.randomUUID(), pack, null)).getId();

        packs.deleteById(pack);

        assertThat(downloads.findById(download)).isEmpty();
    }

    private static Goal goal(UUID user, UUID goalId) {
        Goal goal = new Goal(UUID.randomUUID(), user, goalId);
        goal.apply(new GoalChange(goalId, "Leg day", 0, null, null, null, null, Instant.now(), false));
        return goal;
    }

    private static PackPurchase purchase(UUID user, UUID pack) {
        PackPurchase purchase = new PackPurchase(UUID.randomUUID(), user, pack);
        String id = "txn-" + UUID.randomUUID();
        purchase.apply(new VerifiedTransaction(id, id, "com.hypeman.pack.coach", user, Instant.now(), null, "XCODE"));
        return purchase;
    }

    private UUID savePack() {
        return packs.save(Pack.defaultPack("coach-" + UUID.randomUUID(), "Coach", "Yells at you", false)).getId();
    }

    private int insertIdentity(UUID user, String subject) {
        return transaction.execute(status ->
                identities.insertIfAbsent(UUID.randomUUID(), user, IdentityProvider.APPLE.name(), subject, null));
    }
}
