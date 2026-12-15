package com.thewings.orci.schema;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.thewings.orci.common.id.Ids;
import com.thewings.orci.support.IntegrationTestBase;
import java.sql.Timestamp;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

/** AT-02 and AT-03: the conditional unique indexes of the ERD are enforced by the database. */
class SchemaConstraintsIT extends IntegrationTestBase {

  private static final Timestamp AT = Timestamp.from(NOW);

  @Autowired JdbcTemplate jdbc;

  @Test
  void oneActiveMembershipPerTree() {
    UUID root = insertRootGroup();
    UUID part1 = insertSubGroup(root);
    UUID part2 = insertSubGroup(root);
    UUID user = insertUser("member-" + Ids.next() + "@orci.test");

    UUID first = insertMembership(user, part1, root, "MEMBER");

    assertThatThrownBy(() -> insertMembership(user, part2, root, "MEMBER"))
        .isInstanceOf(DuplicateKeyException.class)
        .hasMessageContaining("ux_membership_active_user_root");

    jdbc.update(
        "UPDATE membership SET membership_status = 'WITHDRAWN' WHERE membership_id = ?", first);
    assertThatNoException().isThrownBy(() -> insertMembership(user, part2, root, "MEMBER"));

    assertThat(countMemberships(user, root, "WITHDRAWN")).isEqualTo(1);
    assertThat(countMemberships(user, root, "ACTIVE")).isEqualTo(1);
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM membership WHERE user_id = ? AND root_group_id = ?",
                Integer.class,
                user,
                root))
        .isEqualTo(2);
  }

  @Test
  void leaderDraftAndEmailUniqueness() {
    // 1. Two ACTIVE LEADER memberships in one group.
    UUID group = insertRootGroup();
    UUID leader1 = insertUser("leader1-" + Ids.next() + "@orci.test");
    UUID leader2 = insertUser("leader2-" + Ids.next() + "@orci.test");
    insertMembership(leader1, group, group, "LEADER");
    assertThatThrownBy(() -> insertMembership(leader2, group, group, "LEADER"))
        .isInstanceOf(DuplicateKeyException.class)
        .hasMessageContaining("ux_membership_active_leader");

    // 2. Two DRAFT versions of one score.
    UUID score = insertScore(group);
    insertVersion(score, "DRAFT");
    assertThatThrownBy(() -> insertVersion(score, "DRAFT"))
        .isInstanceOf(DuplicateKeyException.class)
        .hasMessageContaining("ux_score_version_one_draft");

    // 3. Any number of users without an email.
    UUID withoutEmail1 = insertUser(null);
    UUID withoutEmail2 = insertUser(null);
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM users WHERE user_id IN (?, ?) AND email IS NULL",
                Integer.class,
                withoutEmail1,
                withoutEmail2))
        .isEqualTo(2);

    // 4. Two users with the same email.
    String email = "same-" + Ids.next() + "@orci.test";
    insertUser(email);
    assertThatThrownBy(() -> insertUser(email))
        .isInstanceOf(DuplicateKeyException.class)
        .hasMessageContaining("ux_users_email");
  }

  @Test
  void accompanimentIsAvailableExactlyWithPlaybackRef() {
    UUID group = insertRootGroup();
    UUID score = insertScore(group);
    UUID version = insertVersion(score, "ACTIVE");
    UUID part = insertScorePart(score);

    assertThatThrownBy(() -> insertAccompaniment(version, part, "AVAILABLE", null))
        .isInstanceOf(DataIntegrityViolationException.class)
        .hasMessageContaining("ck_accompaniment_part_playback");
    assertThatThrownBy(() -> insertAccompaniment(version, part, "PENDING", "acc/1.mid"))
        .isInstanceOf(DataIntegrityViolationException.class)
        .hasMessageContaining("ck_accompaniment_part_playback");

    assertThatNoException()
        .isThrownBy(() -> insertAccompaniment(version, part, "AVAILABLE", "acc/2.mid"));
    assertThatNoException().isThrownBy(() -> insertAccompaniment(version, part, "PENDING", null));
  }

  private UUID insertUser(String email) {
    UUID id = Ids.next();
    jdbc.update(
        "INSERT INTO users (user_id, email, password_hash, display_name, account_status,"
            + " timezone, status_changed_at) VALUES (?, ?, ?, ?, 'ACTIVE', 'Asia/Seoul', ?)",
        id,
        email,
        email == null ? null : "hash",
        "user",
        AT);
    return id;
  }

  private UUID insertRootGroup() {
    UUID id = Ids.next();
    jdbc.update(
        "INSERT INTO part_group (group_id, parent_group_id, root_group_id, name, group_status,"
            + " status_changed_at) VALUES (?, NULL, ?, 'root', 'ACTIVE', ?)",
        id,
        id,
        AT);
    return id;
  }

  private UUID insertSubGroup(UUID root) {
    UUID id = Ids.next();
    jdbc.update(
        "INSERT INTO part_group (group_id, parent_group_id, root_group_id, name, group_status,"
            + " status_changed_at) VALUES (?, ?, ?, 'part', 'ACTIVE', ?)",
        id,
        root,
        root,
        AT);
    return id;
  }

  private UUID insertMembership(UUID user, UUID group, UUID root, String role) {
    UUID id = Ids.next();
    jdbc.update(
        "INSERT INTO membership (membership_id, user_id, group_id, root_group_id, role,"
            + " membership_status, status_changed_at) VALUES (?, ?, ?, ?, ?, 'ACTIVE', ?)",
        id,
        user,
        group,
        root,
        role,
        AT);
    return id;
  }

  private int countMemberships(UUID user, UUID root, String status) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM membership"
            + " WHERE user_id = ? AND root_group_id = ? AND membership_status = ?",
        Integer.class,
        user,
        root,
        status);
  }

  private UUID insertScore(UUID group) {
    UUID id = Ids.next();
    jdbc.update(
        "INSERT INTO score (score_id, group_id, title, song_title, source_type)"
            + " VALUES (?, ?, 'title', 'song', 'UPLOADED')",
        id,
        group);
    return id;
  }

  private UUID insertVersion(UUID score, String status) {
    UUID id = Ids.next();
    jdbc.update(
        "INSERT INTO score_version (version_id, score_id, version_status, created_at,"
            + " status_changed_at) VALUES (?, ?, ?, ?, ?)",
        id,
        score,
        status,
        AT,
        AT);
    return id;
  }

  private UUID insertScorePart(UUID score) {
    UUID id = Ids.next();
    jdbc.update(
        "INSERT INTO score_part (score_part_id, score_id, part_name) VALUES (?, ?, '1st')",
        id,
        score);
    return id;
  }

  private void insertAccompaniment(UUID version, UUID part, String status, String ref) {
    jdbc.update(
        "INSERT INTO accompaniment_part (accompaniment_id, version_id, score_part_id,"
            + " playback_data_ref, availability_status) VALUES (?, ?, ?, ?, ?)",
        Ids.next(),
        version,
        part,
        ref,
        status);
  }
}
