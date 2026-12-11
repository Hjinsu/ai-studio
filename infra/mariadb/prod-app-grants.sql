-- 운영 애플리케이션 계정 최소 권한 템플릿 (ADR-025, ADR-026, ADR-058). 비밀번호는 포함하지 않는다.
-- 사용: @APP_USER@, @APP_HOST@, @DB@ 를 실제 값으로 바꿔 migration 이후 DBA가 실행한다. 계정 생성(IDENTIFIED BY)은 별도.
-- DELETE·DDL·SUPER 권한 없음. 원장·감사·불변 이력은 SELECT/INSERT만. 통합 테스트(ProductionGrantsIT)가 이 파일을 그대로 적용해 검증한다.
GRANT SELECT, INSERT, UPDATE ON @DB@.admin_user TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT, INSERT ON @DB@.admin_bootstrap TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT, INSERT ON @DB@.audit_event TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT, INSERT, UPDATE ON @DB@.channel TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT, INSERT ON @DB@.channel_config TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT, UPDATE ON @DB@.budget_control TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT, INSERT ON @DB@.exchange_rate TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT, INSERT, UPDATE ON @DB@.budget_policy TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT, INSERT ON @DB@.budget_policy_revision TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT, INSERT, UPDATE ON @DB@.budget_bucket TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT, INSERT, UPDATE ON @DB@.budget_reservation TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT, INSERT ON @DB@.budget_reservation_bucket TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT, INSERT ON @DB@.cost_log TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT ON @DB@.flyway_schema_history TO '@APP_USER@'@'@APP_HOST@';
-- T03-B(V6) 콘텐츠 도메인. topic·content_revision·queue_command_log는 불변·추가 전용(트리거와 이중 방어).
-- content·content_run은 상태 행. channel_config UNIQUE 추가는 migration 계정 소관(앱 권한 변경 없음).
GRANT SELECT, INSERT ON @DB@.topic TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT, INSERT, UPDATE ON @DB@.content TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT, INSERT ON @DB@.content_revision TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT, INSERT, UPDATE ON @DB@.content_run TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT, INSERT ON @DB@.queue_command_log TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT, INSERT, UPDATE ON @DB@.production_request TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT, INSERT, UPDATE ON @DB@.production_step TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT, INSERT, UPDATE ON @DB@.provider_operation TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT, INSERT, UPDATE ON @DB@.production_discovery TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT, INSERT ON @DB@.production_stage_result TO '@APP_USER@'@'@APP_HOST@';
GRANT UPDATE (body_hash, body_json, validation_json) ON @DB@.production_stage_result TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT, INSERT ON @DB@.production_media_item TO '@APP_USER@'@'@APP_HOST@';
GRANT UPDATE (state, lease_epoch, attempt_no, operation_id, execution_proof_json,
    execution_proof_sha256, recovery_deadline_at, failure_code, updated_at) ON @DB@.production_media_item TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT, INSERT ON @DB@.production_media_asset TO '@APP_USER@'@'@APP_HOST@';
GRANT UPDATE (state, finalized_at) ON @DB@.production_media_asset TO '@APP_USER@'@'@APP_HOST@';

GRANT SELECT, INSERT ON @DB@.production_worker_exchange TO '@APP_USER@'@'@APP_HOST@';
GRANT UPDATE (draft_sha256, result_sha256, applied_at) ON @DB@.production_worker_exchange TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT, INSERT ON @DB@.production_provider_binding TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT, INSERT ON @DB@.production_provider_job TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT, INSERT ON @DB@.production_media_motion_review TO '@APP_USER@'@'@APP_HOST@';
GRANT UPDATE (source_sha256, scenes_json, approvals_json) ON @DB@.production_media_motion_review TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT, INSERT ON @DB@.production_media_cue_review TO '@APP_USER@'@'@APP_HOST@';
GRANT UPDATE (positions_json) ON @DB@.production_media_cue_review TO '@APP_USER@'@'@APP_HOST@';
GRANT UPDATE (next_poll_at) ON @DB@.production_provider_job TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT ON @DB@.media_policy_generation TO '@APP_USER@'@'@APP_HOST@';
GRANT UPDATE (generation, updated_at) ON @DB@.media_policy_generation TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT, INSERT ON @DB@.production_effect_authorization TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT, INSERT ON @DB@.production_effect_verdict TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT, INSERT ON @DB@.production_effect_pointer TO '@APP_USER@'@'@APP_HOST@';
GRANT UPDATE (revision_sha256, reviewer, version) ON @DB@.production_effect_pointer TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT, INSERT ON @DB@.production_script_revision TO '@APP_USER@'@'@APP_HOST@';
GRANT UPDATE (state) ON @DB@.production_script_revision TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT, INSERT ON @DB@.production_script_verdict TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT, INSERT ON @DB@.production_script_approval TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT, INSERT ON @DB@.production_hold TO '@APP_USER@'@'@APP_HOST@';
GRANT UPDATE (production_step_id, hold_code, subject_sha256, subject_ref, created_at) ON @DB@.production_hold TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT, INSERT ON @DB@.production_hold_decision TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT, INSERT ON @DB@.production_spending_hold TO '@APP_USER@'@'@APP_HOST@';
GRANT UPDATE (released_at) ON @DB@.production_spending_hold TO '@APP_USER@'@'@APP_HOST@';
-- V22 (V2-05C): local Worker automation (FAKE mode only)
GRANT SELECT, INSERT ON @DB@.request_automation_grant TO '@APP_USER@'@'@APP_HOST@';
GRANT UPDATE (state, reason, version, updated_at) ON @DB@.request_automation_grant TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT, INSERT ON @DB@.worker_task TO '@APP_USER@'@'@APP_HOST@';
GRANT UPDATE (failure_no, wait_no, version) ON @DB@.worker_task TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT, INSERT ON @DB@.v8_planning_candidate TO '@APP_USER@'@'@APP_HOST@';
GRANT UPDATE (selected_by_run_id) ON @DB@.v8_planning_candidate TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT, INSERT ON @DB@.worker_run TO '@APP_USER@'@'@APP_HOST@';
GRANT UPDATE (state, exit_class, updated_at) ON @DB@.worker_run TO '@APP_USER@'@'@APP_HOST@';
-- V23 (V2-05C): edit director and person-approved resume
GRANT SELECT, INSERT ON @DB@.production_edit_task TO '@APP_USER@'@'@APP_HOST@';
GRANT UPDATE (state, plan_json, plan_sha256, reject_reason, updated_at) ON @DB@.production_edit_task TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT, INSERT ON @DB@.production_vision_task TO '@APP_USER@'@'@APP_HOST@';
GRANT UPDATE (result_json) ON @DB@.production_vision_task TO '@APP_USER@'@'@APP_HOST@';
GRANT UPDATE (approved_retries) ON @DB@.worker_task TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT ON @DB@.app_installation TO '@APP_USER@'@'@APP_HOST@';
GRANT UPDATE (boot_id) ON @DB@.app_installation TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT ON @DB@.operating_pc_registration TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT ON @DB@.subscription_check TO '@APP_USER@'@'@APP_HOST@';

GRANT SELECT ON @DB@.worker_automation_feature TO '@APP_USER@'@'@APP_HOST@';
GRANT UPDATE (execution_level, policy_sha256, expires_at, approved_by, version, updated_at)
    ON @DB@.worker_automation_feature TO '@APP_USER@'@'@APP_HOST@';
GRANT UPDATE (single_job_id, single_attempt, single_epoch, verified_at)
    ON @DB@.request_automation_grant TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT, INSERT, UPDATE ON @DB@.production_mybox_delivery TO '@APP_USER@'@'@APP_HOST@';
-- V28 (V2-05C): the AI that ran each Worker slot, the request's engine mode, approved AIs and AI availability
GRANT UPDATE (engine) ON @DB@.worker_run TO '@APP_USER@'@'@APP_HOST@';
GRANT UPDATE (engine_mode) ON @DB@.request_automation_grant TO '@APP_USER@'@'@APP_HOST@';
GRANT UPDATE (engines) ON @DB@.worker_automation_feature TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT ON @DB@.ai_engine_status TO '@APP_USER@'@'@APP_HOST@';
GRANT UPDATE (state, reason, note, reset_at, updated_by, version, updated_at)
    ON @DB@.ai_engine_status TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT ON @DB@.ai_engine_setting TO '@APP_USER@'@'@APP_HOST@';
GRANT UPDATE (default_mode, updated_by, version, updated_at) ON @DB@.ai_engine_setting TO '@APP_USER@'@'@APP_HOST@';
-- V29 (V2-05C): research documents are insert-only; packs and items are written once; counters only grow
GRANT SELECT, INSERT ON @DB@.research_document TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT, INSERT ON @DB@.request_evidence_pack TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT, INSERT ON @DB@.request_evidence_item TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT, INSERT, UPDATE ON @DB@.request_evidence_budget TO '@APP_USER@'@'@APP_HOST@';
GRANT SELECT, INSERT, UPDATE ON @DB@.research_provider_usage TO '@APP_USER@'@'@APP_HOST@';
