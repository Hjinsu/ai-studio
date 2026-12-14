package com.aistudio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import com.aistudio.content.ContentFixtures;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import com.aistudio.shared.db.DatabaseGuardTestAccess;

/**
 * 기존 DB 업그레이드: 로컬 ai_studio와 같은 V1(collation uca1400) → V2 상태를 만든 뒤 최신(V5)으로 migrate한다 (ADR-014, T02).
 * 허용되지 않은 DB에서는 Flyway 전에 중단하는지도 검증한다 (ADR-024). Docker 필요.
 */
@Tag("integration")
class DatabaseUpgradeIT {

    static final TestDatabases.TestDatabase DB = TestDatabases.create();

    @Test
    void upgradesPopulatedV11WithoutChangingLegacyProductionRows() {
        var old = TestDatabases.create();
        Flyway.configure().dataSource(old.dataSource()).locations("classpath:db/migration")
                .cleanDisabled(true).target("11").load().migrate();
        var jdbc = new JdbcTemplate(old.dataSource());
        var fixtures = new ContentFixtures(jdbc);
        long channel = fixtures.channel();
        long config = fixtures.config(channel, 1);
        jdbc.update("""
                INSERT INTO production_request (channel_id, channel_config_id, requested_by, content_type,
                    pipeline_version, request_key, request_hash, limit_krw, status, created_at)
                VALUES (?, ?, ?, 'SHORTS', 'v2-discovery-1', 'legacy-v11', SHA2('legacy-v11', 256),
                    2000, 'SUCCEEDED', UTC_TIMESTAMP(6))
                """, channel, config, fixtures.admin());
        long request = jdbc.queryForObject("SELECT id FROM production_request WHERE request_key = 'legacy-v11'",
                Long.class);
        jdbc.update("""
                INSERT INTO production_step (production_request_id, stage, status, result_ref)
                VALUES (?, 'RESEARCH', 'SUCCEEDED', 'fake:legacy')
                """, request);
        jdbc.update("""
                INSERT INTO production_discovery (production_request_id, selection_mode, candidate_count, language)
                VALUES (?, 'AUTO', 5, 'en')
                """, request);
        var requestBefore = jdbc.queryForMap("SELECT * FROM production_request WHERE id = ?", request);
        var stepsBefore = jdbc.queryForList("SELECT * FROM production_step WHERE production_request_id = ?", request);
        var discoveryBefore = jdbc.queryForMap("SELECT * FROM production_discovery WHERE production_request_id = ?",
                request);
        var latest = Flyway.configure().dataSource(old.dataSource()).locations("classpath:db/migration")
                .cleanDisabled(true).load();
        assertThat(latest.migrate().migrationsExecuted).isEqualTo(22);
        assertThat(latest.info().current().getVersion().getVersion()).isEqualTo("33");
        assertThat(jdbc.queryForMap("SELECT * FROM production_request WHERE id = ?", request)).isEqualTo(requestBefore);
        assertThat(jdbc.queryForList("SELECT * FROM production_step WHERE production_request_id = ?", request))
                .isEqualTo(stepsBefore);
        var upgradedDiscovery = jdbc.queryForMap("SELECT * FROM production_discovery WHERE production_request_id = ?",
                request);
        assertThat(upgradedDiscovery).containsEntry("worker_exchange_id", null);
        upgradedDiscovery.remove("worker_exchange_id");
        assertThat(upgradedDiscovery).isEqualTo(discoveryBefore);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM production_stage_result", Integer.class)).isZero();
    }

    /** II-RV-05: script revisions, verdicts and the approval stored under V20 survive the new exchange identity. */
    @Test
    void upgradesV20ScriptRevisionsWithTheirHistory() {
        var old = TestDatabases.create();
        Flyway.configure().dataSource(old.dataSource()).locations("classpath:db/migration")
                .cleanDisabled(true).target("20").load().migrate();
        var jdbc = new JdbcTemplate(old.dataSource());
        var fixtures = new ContentFixtures(jdbc);
        long channel = fixtures.channel();
        long config = fixtures.config(channel, 1);
        for (String key : List.of("v20-a", "v20-b")) {
            jdbc.update("""
                    INSERT INTO production_request (channel_id, channel_config_id, requested_by, content_type,
                        pipeline_version, request_key, request_hash, limit_krw, status, created_at)
                    VALUES (?, ?, ?, 'SHORTS', 'v2-media-3', ?, SHA2(?, 256), 2000, 'RUNNING', UTC_TIMESTAMP(6))
                    """, channel, config, fixtures.admin(), key, key);
            long request = jdbc.queryForObject("SELECT id FROM production_request WHERE request_key = ?", Long.class, key);
            jdbc.update("INSERT INTO production_step (production_request_id, stage, status) VALUES (?, 'SCRIPT', 'RUNNING')",
                    request);
            long step = jdbc.queryForObject("SELECT id FROM production_step WHERE production_request_id = ?", Long.class,
                    request);
            Long cause = null;
            for (int no = 1; no <= 3; no++) {
                String body = "{\"text\":\"draft " + no + "\"}";
                jdbc.update("""
                        INSERT INTO production_script_revision (production_request_id, production_step_id, revision_no,
                            body_json, body_sha256, evidence_sha256, cause_verdict_id, state)
                        VALUES (?, ?, ?, ?, SHA2(?, 256), SHA2('evidence', 256), ?, 'CANDIDATE')
                        """, request, step, no, body, body, cause);
                long revision = jdbc.queryForObject("SELECT MAX(id) FROM production_script_revision", Long.class);
                jdbc.update("""
                        INSERT INTO production_script_verdict (script_revision_id, policy_version, reviewer, decision, score,
                            payload_json, payload_sha256) VALUES (?, 'p1', 'codex', ?, 90, '{}', SHA2('{}', 256))
                        """, revision, no < 3 ? "REVISION_REQUIRED" : "APPROVED");
                cause = jdbc.queryForObject("SELECT MAX(id) FROM production_script_verdict", Long.class);
                jdbc.update("UPDATE production_script_revision SET state = ? WHERE id = ?",
                        no < 3 ? "REVISION_REQUIRED" : "APPROVED", revision);
                if (no == 3) {
                    jdbc.update("INSERT INTO production_script_approval (production_request_id, script_revision_id, "
                            + "verdict_id, body_sha256) VALUES (?, ?, ?, SHA2(?, 256))", request, revision, cause, body);
                }
            }
        }
        String columns = "SELECT id, production_request_id, production_step_id, revision_no, body_json, body_sha256, "
                + "evidence_sha256, cause_verdict_id, state, created_at FROM production_script_revision ORDER BY id";
        var revisions = jdbc.queryForList(columns);
        var verdicts = jdbc.queryForList("SELECT * FROM production_script_verdict ORDER BY id");
        var approvals = jdbc.queryForList("SELECT * FROM production_script_approval ORDER BY production_request_id");

        var latest = Flyway.configure().dataSource(old.dataSource()).locations("classpath:db/migration")
                .cleanDisabled(true).load();
        assertThat(latest.migrate().migrationsExecuted).isEqualTo(13);
        latest.validate();
        assertThat(revisions).hasSize(6);
        assertThat(jdbc.queryForList(columns)).isEqualTo(revisions);
        assertThat(jdbc.queryForList("SELECT * FROM production_script_verdict ORDER BY id")).isEqualTo(verdicts);
        assertThat(jdbc.queryForList("SELECT * FROM production_script_approval ORDER BY production_request_id"))
                .isEqualTo(approvals);
        assertThat(jdbc.queryForList("SELECT exchange_ref FROM production_script_revision", String.class))
                .doesNotHaveDuplicates().allMatch(ref -> ref.startsWith("v20:"));
        assertThatThrownBy(() -> jdbc.update("UPDATE production_script_revision SET exchange_ref = 'other'"))
                .hasMessageContaining("immutable");
        // the key still refuses a second revision of one exchange, and a new installation has the same table
        assertThatThrownBy(() -> jdbc.update("INSERT INTO production_script_revision (production_request_id, "
                + "production_step_id, revision_no, body_json, body_sha256, evidence_sha256, cause_verdict_id, state, "
                + "exchange_ref, reviewer, policy_version) SELECT production_request_id, production_step_id, 9, body_json, "
                + "body_sha256, evidence_sha256, (SELECT MAX(id) FROM production_script_verdict), 'CANDIDATE', exchange_ref, "
                + "'r', 'p' FROM production_script_revision LIMIT 1")).hasMessageContaining("uk_psv_exchange");
        var fresh = TestDatabases.create();
        Flyway.configure().dataSource(fresh.dataSource()).locations("classpath:db/migration").cleanDisabled(true).load()
                .migrate();
        String table = "SHOW CREATE TABLE production_script_revision";
        assertThat(((String) jdbc.queryForMap(table).get("Create Table")).replaceAll("AUTO_INCREMENT=\\d+ ", ""))
                .isEqualTo(((String) new JdbcTemplate(fresh.dataSource()).queryForMap(table).get("Create Table"))
                        .replaceAll("AUTO_INCREMENT=\\d+ ", ""));
    }

    /** A V22 Worker state (paused grant, grown counters, an unconfirmed run) survives V23..latest unchanged. */
    @Test
    void upgradesV22WorkerAutomationKeepingPausesCountersAndRuns() {
        var old = TestDatabases.create();
        Flyway.configure().dataSource(old.dataSource()).locations("classpath:db/migration")
                .cleanDisabled(true).target("22").load().migrate();
        var jdbc = new JdbcTemplate(old.dataSource());
        var fixtures = new ContentFixtures(jdbc);
        long channel = fixtures.channel();
        long config = fixtures.config(channel, 1);
        jdbc.update("""
                INSERT INTO production_request (channel_id, channel_config_id, requested_by, content_type,
                    pipeline_version, request_key, request_hash, limit_krw, status, created_at)
                VALUES (?, ?, ?, 'SHORTS', 'v2-media-3', 'v22-a', SHA2('v22-a', 256), 3000, 'RUNNING', UTC_TIMESTAMP(6))
                """, channel, config, fixtures.admin());
        long request = jdbc.queryForObject("SELECT id FROM production_request WHERE request_key = 'v22-a'", Long.class);
        jdbc.update("INSERT INTO request_automation_grant (production_request_id, mode, state, reason, version, "
                + "started_by) VALUES (?, 'FAKE', 'PAUSED', 'WORKER_RUN_UNCONFIRMED', 3, ?)", request, fixtures.admin());
        jdbc.update("INSERT INTO worker_task (production_request_id, task, failure_no, wait_no, failure_limit, version) "
                + "VALUES (?, 'SCRIPT', 2, 1, 2, 4)", request);
        long task = jdbc.queryForObject("SELECT id FROM worker_task", Long.class);
        jdbc.update("""
                INSERT INTO worker_run (production_request_id, worker_task_id, job_id, exchange_attempt, lease_epoch, role,
                    worker_instance, state, exit_class) VALUES
                    (?, ?, 41, 1, 7, 'CLAUDE', '00000000-0000-0000-0000-000000000001', 'ADOPTED', 'OK'),
                    (?, ?, 41, 1, 7, 'CODEX', '00000000-0000-0000-0000-000000000001', 'UNCONFIRMED', NULL)
                """, request, task, request, task);
        String grants = "SELECT production_request_id, mode, state, reason, version, started_by, created_at, updated_at "
                + "FROM request_automation_grant";
        String tasks = "SELECT id, production_request_id, task, failure_no, wait_no, failure_limit, version FROM worker_task";
        String runs = "SELECT id, production_request_id, worker_task_id, job_id, exchange_attempt, lease_epoch, role, "
                + "worker_instance, state, exit_class, created_at, updated_at FROM worker_run ORDER BY id";
        var grantRows = jdbc.queryForList(grants);
        var taskRows = jdbc.queryForList(tasks);
        var runRows = jdbc.queryForList(runs);

        var latest = Flyway.configure().dataSource(old.dataSource()).locations("classpath:db/migration")
                .cleanDisabled(true).load();
        assertThat(latest.migrate().migrationsExecuted).isEqualTo(11);
        latest.validate();
        assertThat(jdbc.queryForList(grants)).isEqualTo(grantRows);
        assertThat(jdbc.queryForList(tasks)).isEqualTo(taskRows);
        assertThat(jdbc.queryForList(runs)).isEqualTo(runRows);
        // the paused grant stays paused as FAKE, counters never reset, and old runs belong to stage exchanges
        assertThat(jdbc.queryForMap("SELECT state, mode, execution_level FROM request_automation_grant"))
                .containsEntry("state", "PAUSED").containsEntry("mode", "FAKE").containsEntry("execution_level", null);
        assertThat(jdbc.queryForObject("SELECT approved_retries FROM worker_task", Integer.class)).isZero();
        assertThat(jdbc.queryForList("SELECT exchange_kind FROM worker_run", String.class)).containsOnly("STAGE");
        assertThat(jdbc.queryForList("SELECT approval_version FROM worker_run", Integer.class)).containsOnlyNulls();
        assertThat(jdbc.queryForObject("SELECT execution_level FROM worker_automation_feature", String.class))
                .isEqualTo("OFF");
        // the widened run key still refuses a second run of the same exchange and role
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO worker_run (production_request_id, worker_task_id, job_id, exchange_attempt, lease_epoch,
                    role, worker_instance, state) VALUES (?, ?, 41, 1, 7, 'CODEX',
                    '00000000-0000-0000-0000-000000000002', 'AUTHORIZED')
                """, request, task)).hasMessageContaining("uk_wr_run");
    }

    /**
     * V28 (AI engine switch): every V27 grant, run, task and approval row is kept byte for byte. Existing grants keep the
     * fixed Claude-author/Codex-review pairing (HYBRID), old runs have no recorded engine (their slot's own AI), the V25
     * approval keeps its policy hash (no engine list), and both AIs start available with new requests defaulting to AUTO.
     */
    @Test
    void upgradesV27KeepingWorkerRunsGrantsAndApprovalsAndAddsTheEngineSwitch() {
        var old = TestDatabases.create();
        Flyway.configure().dataSource(old.dataSource()).locations("classpath:db/migration")
                .cleanDisabled(true).target("27").load().migrate();
        var jdbc = new JdbcTemplate(old.dataSource());
        var fixtures = new ContentFixtures(jdbc);
        long channel = fixtures.channel();
        long config = fixtures.config(channel, 1);
        jdbc.update("""
                INSERT INTO production_request (channel_id, channel_config_id, requested_by, content_type,
                    pipeline_version, request_key, request_hash, limit_krw, status, created_at)
                VALUES (?, ?, ?, 'SHORTS', 'v2-media-3', 'v27-a', SHA2('v27-a', 256), 3000, 'RUNNING', UTC_TIMESTAMP(6))
                """, channel, config, fixtures.admin());
        long request = jdbc.queryForObject("SELECT id FROM production_request WHERE request_key = 'v27-a'", Long.class);
        jdbc.update("INSERT INTO request_automation_grant (production_request_id, mode, state, reason, version, "
                + "started_by) VALUES (?, 'FAKE', 'PAUSED', 'WORKER_UNCONFIRMED', 5, ?)", request, fixtures.admin());
        jdbc.update("INSERT INTO worker_task (production_request_id, task, failure_no, wait_no, failure_limit, version) "
                + "VALUES (?, 'SCRIPT', 1, 0, 2, 3)", request);
        long task = jdbc.queryForObject("SELECT id FROM worker_task", Long.class);
        jdbc.update("""
                INSERT INTO worker_run (production_request_id, worker_task_id, exchange_kind, job_id, exchange_attempt,
                    lease_epoch, role, worker_instance, state, exit_class, approval_version) VALUES
                    (?, ?, 'STAGE', 51, 1, 3, 'CLAUDE', '00000000-0000-0000-0000-000000000027', 'ADOPTED', 'OK', NULL),
                    (?, ?, 'STAGE', 51, 1, 3, 'CODEX', '00000000-0000-0000-0000-000000000027', 'UNCONFIRMED', NULL, NULL),
                    (?, ?, 'VISION', 52, 1, 1, 'CODEX', '00000000-0000-0000-0000-000000000027', 'EXITED', 'FAILED', NULL)
                """, request, task, request, task, request, task);
        jdbc.update("UPDATE worker_automation_feature SET readiness_sha256 = REPEAT('e', 64), "
                + "policy_sha256 = REPEAT('f', 64), version = 4 WHERE id = 1");
        String grants = "SELECT production_request_id, mode, state, reason, version, started_by, execution_level, "
                + "policy_sha256, created_at, updated_at FROM request_automation_grant";
        String tasks = "SELECT * FROM worker_task";
        String runs = "SELECT id, production_request_id, worker_task_id, exchange_kind, job_id, exchange_attempt, "
                + "lease_epoch, role, worker_instance, state, exit_class, approval_version, created_at, updated_at "
                + "FROM worker_run ORDER BY id";
        String feature = "SELECT execution_level, readiness_sha256, policy_sha256, expires_at, approved_by, version, "
                + "updated_at FROM worker_automation_feature";
        var grantRows = jdbc.queryForList(grants);
        var taskRows = jdbc.queryForList(tasks);
        var runRows = jdbc.queryForList(runs);
        var featureRows = jdbc.queryForList(feature);

        var latest = Flyway.configure().dataSource(old.dataSource()).locations("classpath:db/migration")
                .cleanDisabled(true).load();
        assertThat(latest.migrate().migrationsExecuted).isEqualTo(6);
        latest.validate();
        assertThat(jdbc.queryForList(grants)).isEqualTo(grantRows);
        assertThat(jdbc.queryForList(tasks)).isEqualTo(taskRows);
        assertThat(jdbc.queryForList(runs)).isEqualTo(runRows);
        assertThat(jdbc.queryForList(feature)).isEqualTo(featureRows);
        assertThat(jdbc.queryForObject("SELECT engine_mode FROM request_automation_grant", String.class))
                .isEqualTo("HYBRID");
        assertThat(jdbc.queryForList("SELECT engine FROM worker_run", String.class)).containsOnlyNulls();
        assertThat(jdbc.queryForObject("SELECT engines FROM worker_automation_feature", String.class)).isNull();
        assertThat(jdbc.queryForList("SELECT CONCAT(engine, ':', state) FROM ai_engine_status ORDER BY engine",
                String.class)).containsExactly("CLAUDE:AVAILABLE", "CODEX:AVAILABLE");
        assertThat(jdbc.queryForObject("SELECT default_mode FROM ai_engine_setting", String.class)).isEqualTo("AUTO");
        // the run key and constraints still hold; an engine outside the two AIs or a reason without a state is refused
        assertThatThrownBy(() -> jdbc.update("UPDATE worker_run SET engine = 'OTHER' WHERE job_id = 51"))
                .hasMessageContaining("ck_wr_engine");
        assertThatThrownBy(() -> jdbc.update("UPDATE ai_engine_status SET reason = 'OPERATOR' WHERE engine = 'CLAUDE'"))
                .hasMessageContaining("ck_aes_reason");
        assertThatThrownBy(() -> jdbc.update("UPDATE request_automation_grant SET engine_mode = 'ANY'"))
                .hasMessageContaining("ck_rag_engine_mode");
        jdbc.update("UPDATE worker_run SET exit_class = 'USAGE_LIMIT' WHERE job_id = 52");
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO worker_run (production_request_id, worker_task_id, job_id, exchange_attempt, lease_epoch,
                    role, worker_instance, state) VALUES (?, ?, 51, 1, 3, 'CODEX',
                    '00000000-0000-0000-0000-000000000002', 'AUTHORIZED')
                """, request, task)).hasMessageContaining("uk_wr_run");
    }

    /**
     * V29 (research evidence): only new, empty tables are added; existing requests are untouched. The checks keep a
     * READY pack tied to its hash, a FAILED one to its reason, one decision per request and candidate, and excerpt
     * ranges inside a document.
     */
    @Test
    void upgradesV28AddingEmptyEvidenceTablesWithTheirRules() {
        var old = TestDatabases.create();
        Flyway.configure().dataSource(old.dataSource()).locations("classpath:db/migration")
                .cleanDisabled(true).target("28").load().migrate();
        var jdbc = new JdbcTemplate(old.dataSource());
        var fixtures = new ContentFixtures(jdbc);
        long channel = fixtures.channel();
        long config = fixtures.config(channel, 1);
        jdbc.update("""
                INSERT INTO production_request (channel_id, channel_config_id, requested_by, content_type,
                    pipeline_version, request_key, request_hash, limit_krw, status, created_at)
                VALUES (?, ?, ?, 'SHORTS', 'v2-media-3', 'v28-a', SHA2('v28-a', 256), 3000, 'RUNNING', UTC_TIMESTAMP(6))
                """, channel, config, fixtures.admin());
        long request = jdbc.queryForObject("SELECT id FROM production_request WHERE request_key = 'v28-a'", Long.class);
        var before = jdbc.queryForMap("SELECT * FROM production_request WHERE id = ?", request);

        var latest = Flyway.configure().dataSource(old.dataSource()).locations("classpath:db/migration")
                .cleanDisabled(true).load();
        assertThat(latest.migrate().migrationsExecuted).isEqualTo(5);
        latest.validate();
        assertThat(jdbc.queryForMap("SELECT * FROM production_request WHERE id = ?", request)).isEqualTo(before);
        for (String table : List.of("research_document", "request_evidence_pack", "request_evidence_item",
                "request_evidence_budget", "research_provider_usage")) {
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class)).as(table).isZero();
        }

        String body = "Ice is less dense than liquid water.";
        jdbc.update("""
                INSERT INTO research_document (document_hash, source, kind, tier, url, title, publisher, license,
                    raw_sha256, body, retrieved_at)
                VALUES (SHA2(?, 256), 'OPENALEX', 'ABSTRACT', 'PEER_REVIEWED', 'https://doi.org/10.1/a', 'Ice',
                    'J', 'CC0', REPEAT('a', 64), ?, UTC_TIMESTAMP(6))
                """, body, body);
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO research_document (document_hash, source, kind, tier, url, title, publisher, license,
                    raw_sha256, body, retrieved_at)
                VALUES (REPEAT('b', 64), 'WEBSEARCH', 'ABSTRACT', 'PEER_REVIEWED', 'https://x.org', 'X', 'X', 'X',
                    REPEAT('a', 64), 'x', UTC_TIMESTAMP(6))
                """)).hasMessageContaining("ck_rd_source");
        assertThatThrownBy(() -> jdbc.update("INSERT INTO request_evidence_pack (production_request_id, candidate_id, "
                + "status) VALUES (?, 1, 'READY')", request)).hasMessageContaining("ck_rep_status");
        assertThatThrownBy(() -> jdbc.update("INSERT INTO request_evidence_pack (production_request_id, candidate_id, "
                + "status, reason, pack_sha256) VALUES (?, 1, 'FAILED', 'NO_DOCUMENTS', REPEAT('c', 64))", request))
                .hasMessageContaining("ck_rep_status");
        jdbc.update("INSERT INTO request_evidence_pack (production_request_id, candidate_id, status, pack_sha256) "
                + "VALUES (?, 1, 'READY', REPEAT('c', 64))", request);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO request_evidence_pack (production_request_id, candidate_id, "
                + "status, reason) VALUES (?, 1, 'FAILED', 'NO_DOCUMENTS')", request))
                .hasMessageContaining("uq_rep_candidate");
        long pack = jdbc.queryForObject("SELECT id FROM request_evidence_pack", Long.class);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO request_evidence_item (pack_id, ordinal, document_hash, "
                + "question_index, excerpt_start, excerpt_end) VALUES (?, 1, SHA2(?, 256), 0, 5, 5)", pack, body))
                .hasMessageContaining("ck_rei_range");
        assertThatThrownBy(() -> jdbc.update("INSERT INTO request_evidence_item (pack_id, ordinal, document_hash, "
                + "question_index, excerpt_start, excerpt_end) VALUES (?, 1, REPEAT('d', 64), 0, 0, 5)", pack))
                .hasMessageContaining("fk_rei_document");
        jdbc.update("INSERT INTO request_evidence_item (pack_id, ordinal, document_hash, question_index, excerpt_start, "
                + "excerpt_end) VALUES (?, 1, SHA2(?, 256), 0, 0, ?)", pack, body, body.length());
        assertThatThrownBy(() -> jdbc.update("INSERT INTO research_provider_usage (provider, usage_day) "
                + "VALUES ('BING', UTC_DATE())")).hasMessageContaining("ck_rpu_provider");
        // FULLTEXT reuse search works on the stored text
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM research_document WHERE MATCH(title, body) "
                + "AGAINST ('liquid water' IN NATURAL LANGUAGE MODE)", Integer.class)).isEqualTo(1);
    }

    private static Flyway flyway(String target) {
        var configuration = Flyway.configure()
                .dataSource(DB.dataSource())
                .locations("classpath:db/migration")
                .cleanDisabled(true);
        if (target != null) {
            configuration.target(target);
        }
        return configuration.load();
    }

    private static String databaseCollation(JdbcTemplate jdbc) {
        return jdbc.queryForObject("SELECT default_collation_name FROM information_schema.schemata "
                + "WHERE schema_name = DATABASE()", String.class);
    }

    @Test
    void refusesToMigrateUnexpectedDatabaseThenUpgradesV1DatabaseToLatest() {
        JdbcTemplate jdbc = new JdbcTemplate(DB.dataSource());

        // 1) 허용 DB 이름이 다르면 Flyway 전에 중단하고 스키마 이력을 만들지 않는다
        assertThatThrownBy(() -> DatabaseGuardTestAccess.guardedMigrate(flyway(null), "ai_studio_test"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(DB.name());
        Integer historyTables = jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables "
                + "WHERE table_schema = DATABASE() AND table_name = 'flyway_schema_history'", Integer.class);
        assertThat(historyTables).isZero();

        // 2) 로컬 ai_studio와 같은 V1 상태 재현: collation이 서버 매핑값(uca1400)으로 바뀐다
        flyway("1").migrate();
        assertThat(databaseCollation(jdbc)).isEqualTo("utf8mb4_uca1400_ai_ci");

        // 3) V2 기존 DB 상태 재현 후 최신(V5)으로 업그레이드
        flyway("2").migrate();
        assertThat(databaseCollation(jdbc)).isEqualTo("utf8mb4_unicode_ci");
        DatabaseGuardTestAccess.guardedMigrate(flyway(null), DB.name());
        List<String> versions = jdbc.queryForList(
                "SELECT version FROM flyway_schema_history WHERE success = 1 ORDER BY installed_rank", String.class);
        assertThat(versions).containsExactly("1", "2", "3", "4", "5", "6", "9", "10", "11", "12", "13", "14", "15", "16", "17", "18", "19", "20", "21", "22", "23", "24", "25", "26", "27", "28", "29", "30", "31", "32", "33");
        assertThat(databaseCollation(jdbc)).isEqualTo("utf8mb4_unicode_ci");
        assertThat(flyway(null).info().pending()).isEmpty();
        // V6(T03-B): 기존 channel_config에 소유권 대체 키 추가, 도메인 테이블 생성. T02 데이터 보존은 ContentUpgradeIT
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.table_constraints"
                + " WHERE table_schema = DATABASE() AND table_name = 'channel_config'"
                + " AND constraint_name = 'uk_channel_config_owner' AND constraint_type = 'UNIQUE'", Integer.class))
                .isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT table_name FROM information_schema.tables WHERE table_schema = DATABASE()",
                String.class)).contains("topic", "content", "content_revision", "content_run", "queue_command_log");
    }
}
