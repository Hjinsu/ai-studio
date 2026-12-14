package com.aistudio.shared.db;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/**
 * Flyway migration 규칙 검사 (ADR-009, ADR-014, docs/03_DATABASE.md).
 */
class MigrationConventionTest {

    private static final Pattern FILE_NAME = Pattern.compile("V\\d+__[a-z0-9_]+\\.sql");

    /** 적용된 migration은 수정 금지. 새 migration은 여기에 추가하고, 기존 값은 바꾸지 않는다. */
    private static final Map<String, String> APPLIED_SHA256 = Map.ofEntries(
            Map.entry("V1__initial_baseline.sql", "ad01a05c036f7d63f690a1197e83706a67c83b0c0dd6652744cb481cbf8dbc79"),
            Map.entry("V2__fix_database_collation.sql", "7e65c9546f7333d41c6611d5e9eccca75e7d936cc0572ac2d4796c687e977151"),
            Map.entry("V3__create_admin_and_audit.sql", "4224b08f5e0149829b27e1dcef51fd7b7e3f33faa6720a975834eed23b1b6384"),
            Map.entry("V4__create_channel.sql", "06d9de8f625d4575f9bc278263cd70a336535305a018bc3e977dcfd2e47d98ec"),
            Map.entry("V5__create_budget_and_ledger.sql", "a5d798c38c636d56d1974d8eb4494db46e9fcd8916ebd65d8ac3de325aa9ea5d"),
            // V6: T03-B-FIX(RV-B-01/03) 미배포 보완, 사용자 예외 승인(2026-11-25). 이전 값 4fa717cc…0c9b(a2500a8)
            Map.entry("V6__create_content_domain.sql", "304900fda20821c83a9f3f3a56c9568f4215544158020569bd6f36e9d2412588"),
            Map.entry("V9__create_production_contract.sql", "ad1a8974d010afe54d5215174e1cc9ca8661a0ee30817e52ed122913afbc9957"),
            Map.entry("V10__create_production_discovery.sql", "83878c9553675f259e14421462f183f7bfb99bcdcfe3d3f4508785fe85debccc"),
            Map.entry("V11__preserve_discovery_rechecks.sql", "f124242b3a3ae274528a811a015b375a2f202a9e45d59440fb17e07f9f8a3e32"),
            Map.entry("V12__create_production_stage_result.sql", "ddb685a9df80db7adc38d5e1d65eac2d3b3385594b659a37ebaf7555787ec7fc"),
            Map.entry("V13__create_production_media.sql", "ef17f6be6104c5a9f46b37e98d696e45c87ac3cf456b740eb653bbe38fdf770c"),
            Map.entry("V14__real_production_contract.sql", "d419183b66b0366606f3e13450cbc83423babc8514dbf262dc989828e2ce2433"),
            Map.entry("V15__production_result_ownership.sql", "bbb72cfad8e82df493460e75450bac758ec0176afc45e9690db2e60fc422b0d4"),
            Map.entry("V16__media_cue_review.sql", "c483a63c811e62c0e2d51894ca85254e278783eaa8c5ebe68980e817968d2eb9"),
            Map.entry("V17__production_provider_binding.sql", "f17575252bba7828c34dad9e45b17866c51095799cab98c2d57db9a196560179"),
            Map.entry("V18__media_motion_review.sql", "05bd4104191b8161544c0f9bf3fec6f11b60c5c952d2ad0bda6ca6d21ae8d97a"),
            Map.entry("V19__effect_attempt_contract.sql", "d85bd978233a1a32875966f426ff5babd501f297840a1cc5a70df0bdcf120582"),
            Map.entry("V20__script_approval.sql", "234291a44f660f7bf96a498b03b5eddf81c08acda9e2fae7493351758b3c6094"),
            // V21: 운영 미적용 상태에서 II-RV-05(V20 데이터 업그레이드) 보완(2026-12-02). 이전 값 c4f6d7c6…3c31
            Map.entry("V21__attempt_pipeline_connection.sql",
                    "654d6e698d839c342635c8a57c2e9442b12b3fa782b6880b9c5a82104e359e42"),
            Map.entry("V22__local_worker_automation.sql", "b5dbcf32489b625ff861834c8223d69d36d09ae185b6de3188c8e97466f9424b"),
            Map.entry("V23__edit_director.sql", "9f42d183972d05fe4627a69a2c836cb6fc9b2a8ea92dff2b9609ac0e493ce3fc"),
            Map.entry("V24__operating_worker_environment.sql", "163bba3353cade64a5133a59fedfd84690affd750fa4e63b2d7221be9b05694e"),
            Map.entry("V25__worker_execution_approvals.sql", "cf3b28e6ed865c631f26e9a3ff23c268854b15e9a7f4e9e1bf848157091f40b6"),
            Map.entry("V26__operational_vision_exchange.sql", "8c13d9cb888956a6c84586887d42ff68c7c325356ef0f32f3ddf37413eba7007"),
            Map.entry("V27__mybox_delivery.sql", "ba753a01650b167f390f31e6e2a95f559028b3a9ae3501079e2d81cf10e43d04"),
            Map.entry("V28__ai_engine_switch.sql", "af3c5d596ea007ab0dbcb78fdacd557fb6f4f3b7aa24b4ea0fd29d4dd4879bd5"),
            Map.entry("V29__research_evidence.sql", "814ac6fd1dc6f7830fd231839eb2d9c427dd605607629fa277e511711466d566"),
            Map.entry("V30__script_hold_after_attempts.sql", "c47a8761c7271ec7a639b8d6e62bb408cb74782a1977d83ca8698604ab48cc9e"),
            Map.entry("V31__v8_script_candidate_selection.sql", "38fc431bb3023cd2b694999b429675ba2b28b95436b5c124793371cceff6afd5"),
            Map.entry("V32__v8_planning_candidates.sql", "5f423d1a551d84c1943f51cf1e4539b130278fd73a35ab7de836bd56496f1dfc"),
            Map.entry("V33__configured_video_budget.sql", "936c90738ea5ec830d5c09b2bb9a63d65d9e136649f2e2f465f62b700760189b"));

    /** V1은 ADR-014 이전 기준선이므로 collation 규칙 검사에서 제외한다 (수정 금지). */
    private static final List<String> COLLATION_RULE_EXEMPT = List.of("V1__initial_baseline.sql");

    private static Map<String, String> migrations() throws IOException {
        Resource[] resources = new PathMatchingResourcePatternResolver().getResources("classpath*:db/migration/*.sql");
        Map<String, String> contents = new TreeMap<>();
        for (Resource resource : resources) {
            String text = resource.getContentAsString(StandardCharsets.UTF_8).replace("\r\n", "\n");
            contents.put(resource.getFilename(), text);
        }
        return contents;
    }

    @Test
    void fileNamesFollowConvention() throws IOException {
        assertThat(migrations().keySet()).allMatch(name -> FILE_NAME.matcher(name).matches());
    }

    @Test
    void appliedMigrationsAreUnchanged() throws IOException {
        Map<String, String> contents = migrations();
        APPLIED_SHA256.forEach((name, expected) -> {
            assertThat(contents).as("적용된 migration 삭제 금지: %s", name).containsKey(name);
            assertThat(sha256(contents.get(name))).as("적용된 migration 수정 금지: %s", name).isEqualTo(expected);
        });
    }

    @Test
    void newMigrationsAreRegisteredForChangeDetection() throws IOException {
        assertThat(APPLIED_SHA256.keySet())
                .as("새 migration은 적용 후 APPLIED_SHA256에 등록한다")
                .containsAll(migrations().keySet());
    }

    @Test
    void charsetIsAlwaysPairedWithUnicodeCiCollation() throws IOException {
        // MariaDB 11.2+: CHARSET만 지정하면 DB 기본값이 아닌 character_set_collations(uca1400)가 적용된다
        migrations().forEach((name, text) -> {
            if (COLLATION_RULE_EXEMPT.contains(name)) {
                return;
            }
            String sql = text.replaceAll("--[^\n]*", "").toLowerCase(Locale.ROOT);
            Arrays.stream(sql.split(";"))
                    .filter(statement -> statement.contains("charset") || statement.contains("character set"))
                    .forEach(statement -> assertThat(statement)
                            .as("%s: CHARSET 지정 시 COLLATE utf8mb4_unicode_ci 명시", name)
                            .containsPattern("collate\\s*=?\\s*(utf8mb4_unicode_ci|ascii_bin)"));
            assertThat(sql).as("%s: uca1400 collation 사용 금지", name).doesNotContain("uca1400");
        });
    }

    /**
     * 정확 비교가 필요한 컬럼만 utf8mb4_bin을 허용한다(ADR-053). 그 외 COLLATE 지정은 utf8mb4_unicode_ci만 허용.
     * 목록을 바꾸려면 설계(docs/design/T02_DATA_MODEL.md §2)와 함께 바꾼다.
     */
    private static final Set<String> BINARY_COLLATION_COLUMNS = Set.of(
            "admin_user.password_hash",
            "budget_reservation.request_key",
            "budget_reservation.request_fingerprint",
            "cost_log.event_key",
            "cost_log.event_fingerprint",
            "cost_log.request_key",
            // T03-B(V6): 정규화 hash·revision hash·manifest hash와 멱등 키·지문
            "topic.normalized_hash",
            "content_revision.revision_hash",
            "content_run.output_manifest_hash",
            "queue_command_log.request_key",
            "queue_command_log.request_fingerprint",
            "production_request.request_key",
            "production_request.request_hash",
            "production_request.selection_hash",
            "production_step.target_key",
            "provider_operation.effect_key",
            "provider_operation.request_hash",
            "provider_operation.evidence_hash",
            "production_stage_result.input_hash",
            "production_stage_result.body_hash",
            // V2-05B(V19): logical effect targets and provider identities are case sensitive
            "production_effect_authorization.logical_target",
            "production_effect_authorization.basis_id",
            "production_effect_verdict.reviewer",
            "production_effect_pointer.reviewer",
            "provider_operation.logical_target",
            "provider_operation.provider_request_id");

    private static final Pattern CREATE_TABLE = Pattern.compile("(?:create|alter)\\s+table\\s+(\\w+)");
    private static final Pattern COLUMN_COLLATE = Pattern.compile("^\\s*(?:add\\s+(?:column\\s+)?)?(\\w+)\\s+[^\\n]*?\\bcollate\\s*=?\\s*(\\w+)");

    @Test
    void columnCollationsAreUnicodeCiOrAllowedBinary() throws IOException {
        Set<String> binaryColumnsFound = new TreeSet<>();
        migrations().forEach((name, text) -> {
            if (COLLATION_RULE_EXEMPT.contains(name)) {
                return;
            }
            String sql = text.replaceAll("--[^\n]*", "").toLowerCase(Locale.ROOT);
            for (String statement : sql.split(";")) {
                Matcher table = CREATE_TABLE.matcher(statement);
                String tableName = table.find() ? table.group(1) : "(none)";
                for (String line : statement.split("\n")) {
                    Matcher column = COLUMN_COLLATE.matcher(line);
                    if (!column.find() || line.trim().startsWith("alter database")) {
                        continue;
                    }
                    String collation = column.group(2);
                    String qualified = tableName + "." + column.group(1);
                    if (collation.equals("utf8mb4_bin")) {
                        assertThat(BINARY_COLLATION_COLUMNS)
                                .as("%s: utf8mb4_bin 허용 목록에 없는 컬럼 %s", name, qualified)
                                .contains(qualified);
                        binaryColumnsFound.add(qualified);
                    } else if (collation.equals("ascii_bin")) {
                        assertThat(qualified).isIn("production_media_item.target_key",
                                // V23 (V2-05C): hashes and ids compared byte for byte
                                "production_edit_task.input_sha256", "production_edit_task.plan_sha256",
                                "production_vision_task.input_sha256",
                                "app_installation.installation_id", "app_installation.boot_id",
                                "operating_pc_registration.installation_id", "operating_pc_registration.secret_sha256",
                                // V24/V25: Worker approval and environment fingerprints
                                "operating_pc_registration.environment_sha256",
                                "worker_automation_feature.readiness_sha256", "worker_automation_feature.policy_sha256",
                                "request_automation_grant.profile_sha256", "request_automation_grant.policy_sha256",
                                "subscription_check.account_sha256", "subscription_check.cli_sha256",
                                "subscription_check.arguments_sha256",
                                "production_media_item.input_sha256", "production_media_item.execution_proof_sha256",
                                "production_media_asset.role", "production_media_asset.relative_path",
                                "production_media_asset.sha256", "production_media_asset.final_role",
                                "production_worker_exchange.input_sha256", "production_worker_exchange.selection_sha256",
                                "production_worker_exchange.draft_sha256", "production_worker_exchange.result_sha256",
                                "production_provider_job.provider_namespace", "production_provider_job.provider_job_id",
                                "production_provider_job.submission_sha256",
                                "production_effect_authorization.input_sha256",
                                "production_effect_authorization.basis_sha256",
                                "production_effect_authorization.revision_sha256",
                                "production_effect_verdict.result_sha256", "production_effect_verdict.revision_sha256",
                                "production_effect_verdict.detail_sha256", "production_effect_pointer.revision_sha256",
                                "provider_operation.input_sha256", "provider_operation.basis_sha256",
                                "production_script_revision.body_sha256", "production_script_revision.evidence_sha256",
                                "production_script_verdict.payload_sha256", "production_script_approval.body_sha256",
                                "production_hold.subject_sha256", "production_hold_decision.subject_sha256",
                                "production_mybox_delivery.sha256", "production_mybox_delivery.root_id",
                                "production_mybox_delivery.folder_id", "production_mybox_delivery.remote_id",
                                // V29 (V2-05C): research document and evidence pack hashes
                                "research_document.document_hash", "research_document.raw_sha256",
                                "request_evidence_pack.pack_sha256", "request_evidence_item.document_hash");
                    } else {
                        assertThat(collation).as("%s: %s collation", name, qualified).isEqualTo("utf8mb4_unicode_ci");
                    }
                }
            }
        });
        assertThat(binaryColumnsFound).as("허용 목록과 실제 utf8mb4_bin 컬럼 일치").isEqualTo(BINARY_COLLATION_COLUMNS);
    }

    private static String sha256(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
