# V2-05 회사 PC 운영 DB 백업 및 migration 리허설

2026-12-01 KST · Codex · **리허설 완료, 운영 적용 별도 승인 대기**

> **최종 제품과의 관계(2026-12-01 확인)**: 이 리허설의 제품 기준 `cb2837b`과 최종 승인 기준 `a511024` 사이의 변경은 `.github/workflows/ci.yml`의 CI 대상 한 줄, `STATE.md`, 검수·미해결 조건 문서뿐이다. `backend/src/main`(migration V1~V18 포함), 빌드 설정, `infra`, 프런트 소스에는 변경이 없다. 따라서 이 리허설 결과(V6·V9~V18 적용, prod 기동)는 최종 제품에 그대로 유효하다. 운영 DB 적용은 별도 승인 대상이다.
브랜치 v2/05-paid-policy-fix · 제품 기준 cb2837b8d39efe70019d4df2817d8b79f97ac5ec · PP-R01~03 독립 검수 대기

[회사 PC 운영 준비 가이드](../guides/V2-05_COMPANY_OPERATIONS_PREPARATION.md)의 절차를 사용했다. DB 변경은 별도 임시 인스턴스로 제한했다. 운영용 MariaDB 서비스는 중단하지 않았다.

## 백업

- 대상은 로컬 3306의 AI Studio 전용 ai_studio 스키마였다. 백업 직전 SELECT DATABASE()와 Flyway 성공 이력 V1~V5를 확인했다.
- 생성 시각 **2026-12-01 13:05:01 KST**, 크기 **51,494바이트**.
- 파일 **%USERPROFILE%/AI-Studio-Backups/2026-12-01/ai-studio-v5-17112e825f7d4df6ba5336a87cf6fba1.sql**.
- SHA-256 **353d500a33cfa29423c94bac4445f8ace2572d463c402154707a5ebe52bc8ee6**. 저장 직후와 리허설 종료 후 같은 값이었다. 파일 ACL에서 Everyone, Authenticated Users, 로컬 Users 허용 항목이 발견되지 않았다.
- MariaDB 11.8.2의 mariadb-dump를 single-transaction, quick, triggers, routines, events, hex-blob, utf8mb4 모드로 실행했다. 시스템 계정과 Git 외부 미디어 Workspace는 이 스키마 백업의 범위 밖이다. 비밀번호·키와 SQL 덤프는 Git 밖에 두었다.

## 격리 복원 및 검증

| 항목 | 결과 |
|---|---|
| 격리 | 127.0.0.1:3460, 별도 임시 datadir, binlog ON. 운영과 구분된 ai_studio 스키마와 격리 자격 증명. 백엔드는 127.0.0.1:18086에만 바인딩했다. |
| 원본 복원 | 14개 테이블의 행 수·정렬 데이터 SHA-256, 트리거 15개 및 Flyway V1~V5 이력·체크섬이 일치했다. 서버별 CHECKSUM TABLE EXTENDED는 budget_policy에서 값이 달라 두 스키마의 세션 시간대를 UTC로 맞춘 논리 데이터 검증으로 판정했다. |
| migration | V6, V9~V18 **11개 모두 성공**. 사후 Flyway 이력 **16/16 성공**, SQL 체크섬 **16/16 일치**. V1~V5 이력 보존. |
| 기존 데이터 | Flyway 이력을 제외한 기존 테이블 **13/13**의 행 수와 정렬된 전체 행의 논리 SHA-256이 일치했다. 관리자·채널 설정·예산 및 비용 데이터가 이 확인에 포함됐다. 원문 행은 출력·기록하지 않았다. 운영 스키마도 사후 비교에서 백업 전과 같았다. |
| 참조 무결성 | InnoDB 31개 CHECK TABLE OK. FK 55개 전체에 복합키를 포함한 고아 행 검사를 적용해 0건. PK 31, UNIQUE 39, CHECK 152 및 제작·미디어·Worker·승인 테이블 생성 확인. |
| 제품 기동 | gradlew.bat :backend:bootJar 성공. Java 21과 prod profile에서 별도 앱·migration 계정을 사용해 첫 기동과 migration 완료 후 health UP. 이어서 격리 앱 계정에 prod-app-grants.sql의 권한을 적용하고 재기동했다. Flyway validate 16/16, V18 최신·추가 적용 0건, health UP. |
| 발송 차단 | 앱 환경의 공급자 키를 전달하지 않았다. 실제·Fake 미디어 발송, executor 자동 시작, Worker 실행, 실제 파이프라인을 비활성 상태로 두었다. |
| 음원 연결 | 동일 격리 properties를 읽어 제품 AudioLibrary.load로 카탈로그 헤더 확인. %USERPROFILE%/AI-Studio-Assets/audio-2026-12-ifnova-r2, ifnova-audio-2026-12-ops-r2, 155개, SHA-256 16aba4f74b9072755caffe12b8b89195308791eb8154cd8f8c8bd9123c4bae29. 개별 음원 전체 검사와 E2E는 반복하지 않았다. |

V7은 T03-C Git 커밋 e7ef738의 backend/src/main/resources/db/migration/V7__create_queue_engine.sql이다. V8은 T03-D 커밋 3a976e1의 docs/plans/t03-final/V8__create_content_budget_contract.draft.sql에 있는 초안이다. V2-01은 V1~V6을 유지하고 두 WIP 파일을 배포 migration에 포함하지 않기로 했다. V9 도입 커밋은 5cba9a8이다. 이 DB에는 V7/V8 이력이 없었으며, 해당 이력이 있는 DB는 별도 승인된 이관 계획이 필요하다. [V2-01 구현 계획](../v2/V2-01_IMPLEMENTATION_PLAN.md)

## 별도 승인 후 운영 적용

독립 검수와 사용자 운영 적용 승인 뒤 제품 SHA, 대상 DB, 백업 해시, 복원 가능성, 유지보수 창을 재확인한다. AI_STUDIO_DB_URL·USER·PASSWORD 및 별도 AI_STUDIO_DB_MIGRATION_USER·PASSWORD를 실행 프로세스에만 주입한다. 앱 DB와 migration DB가 모두 같은 전용 스키마인지 먼저 확인한다. Flyway 계정은 migration DDL과 binlog 환경에서의 트리거 생성에 필요한 권한을 갖춰야 한다. 사후 앱 권한은 repo의 infra/mariadb/prod-app-grants.sql에 따라 승인된 계정에 설정한다.

운영 준비 가이드의 부팅 변수 $Java, $Jar, $ConfigUri를 승인된 제품과 Git 외부 설정에 맞춘 뒤 **별도 migration 승인 시에만** 실행할 명령이다. 이 작업에서 운영에는 실행하지 않았다.

~~~powershell
& $Java -jar $Jar --spring.profiles.active=prod "--spring.config.additional-location=$ConfigUri" --spring.flyway.enabled=true --spring.flyway.validate-on-migrate=true --server.address=127.0.0.1 --ai-studio.production.executor.enabled=false --ai-studio.production.executor.auto-start=false --ai-studio.production.media.real-pipeline-enabled=false --ai-studio.production.media.real-dispatch-enabled=false --ai-studio.production.media.providers.fake-dispatch-enabled=false
~~~

정상 적용 후 이력 성공 16건과 V18, 후속 Flyway validate, 데이터 보존·FK 및 health를 다시 확인한다. 스키마 확인 전 Worker와 제작을 시작하지 않는다. Scratch 후보 6개는 운영 DB에서 lease와 비용 예약을 별도로 확인하며 그대로 보존했다.

## 실패 시 복구

1. 실패 시 백엔드·발송을 중지 상태로 두고 Flyway 로그의 실패 버전과 읽기 전용 이력을 보존한다. MariaDB DDL은 일부 이미 커밋됐을 수 있다. 반복 기동, SQL 개별 재실행, Flyway repair, 운영 원본에 덤프 덮어쓰기는 하지 않는다.
2. 정합성이 검증된 백업의 SHA-256을 다시 대조한다. 운영 준비 가이드의 격리 복원 명령으로 **별도 빈 인스턴스**에 복원하고 테이블·데이터·이력·트리거를 확인한다. 이 환경에서 원인에 맞는 재리허설 계획을 마련한다.
3. 서비스 복원이나 DB 연결 대상 전환은 운영자가 별도로 승인한다. 복원된 V5 상태에는 V2-05 제품을 바로 기동하지 않는다. 실패 인스턴스와 백업을 보존하며, 원인 해결 후 사용자 승인 범위에서 재적용한다.

격리 백엔드의 확인된 프로세스를 종료했고 임시 MariaDB는 mariadb-admin shutdown으로 종료했다. 두 포트가 해제됐고 운영 3306의 서비스와 PID가 유지됐다. 격리 로그·검증 기록은 Git 밖에 보존했다. 운영 스키마·데이터·설정 변경, 제품 코드 변경, 유료 호출, 공급자 활성화, 무인 Worker, 업로드 및 브랜치 병합 없음.

## 재개 후 최소 smoke와 백업 데이터 수량

기존 논리 백업·격리 복원·migration을 재실행하지 않았다. 백업 SHA-256을 재확인하고 기존 격리 V18 인스턴스만 다시 기동했다. 운영 서비스의 MariaDB 11.8.2 및 성공 이력 V1~V5·실패 0건을 읽기 전용으로 다시 확인했다. 회사 PC Java 21.0.13, Node 24.21.0 및 FFmpeg 9.1을 확인했다.

- 백업 시 주요 수량은 관리자 1, 채널 1, 채널 설정 3, 예산 정책 6, 정책 이력 7, 예산 예약 및 비용 원장 각 0, 감사 기록 22, Flyway 5였다. 실제 값과 개인정보는 출력하지 않았다.
- 같은 V18 격리 스키마로 백엔드 health UP 및 Flyway validate 16/16·추가 적용 0건을 다시 확인했다. 격리 스키마에만 합성 관리자를 추가해 로그인과 인증 세션 조회가 HTTP 200임을 확인했다. 보존된 실제 관리자 자격 증명은 사용하지 않았다. 합성 로그인 흔적은 원본 보존 검증이 끝난 뒤 격리 사본에만 생겼다.
- 보호 실행기의 별도 S:/s/company-db-smoke-65dd0442에서 FFmpeg·FFprobe ready가 성공했다. 기존 scratch 6개는 보존했고 운영 DB의 lease와 비용 예약은 미확인이다.
- 격리 Worker 교환 루트와 requestScript/draftScript/resultScript를 새로 준비해 해당 설정으로 앱을 기동했다. executor 자동 시작과 실제·Fake 발송은 계속 비활성 상태였으며 Worker 명령은 실행하지 않았다. 프런트는 Vite의 AI_STUDIO_BACKEND_URL 및 /api·/actuator 프록시 설정을 확인했다. Vite 서버 및 브라우저 전체 E2E는 실행하지 않았다.
- 기동 시험 뒤 격리 DB와 앱을 종료하고 3460·18086 해제를 확인했다. 운영 3306과 서비스는 계속 실행됐다.

## 최종 후보 비교 기준

기준은 사용자 지정 제품 SHA cb2837b8d39efe70019d4df2817d8b79f97ac5ec다. 이번은 독립 검수 완료 전 사전 리허설이다. 다음 해시는 Git blob 원본 바이트 기준이며 작업 트리 줄바꿈의 영향을 받지 않는다. migration별 restored는 백업 이력 복원, applied는 이번 신규 적용 성공이다.

| SQL 파일 | Flyway 체크섬 | SHA-256 | 결과 |
|---|---:|---|---|
| V1__initial_baseline.sql | 1544714360 | ad01a05c036f7d63f690a1197e83706a67c83b0c0dd6652744cb481cbf8dbc79 | restored |
| V2__fix_database_collation.sql | 1111796244 | 7e65c9546f7333d41c6611d5e9eccca75e7d936cc0572ac2d4796c687e977151 | restored |
| V3__create_admin_and_audit.sql | -1831944617 | 4224b08f5e0149829b27e1dcef51fd7b7e3f33faa6720a975834eed23b1b6384 | restored |
| V4__create_channel.sql | -337571691 | 06d9de8f625d4575f9bc278263cd70a336535305a018bc3e977dcfd2e47d98ec | restored |
| V5__create_budget_and_ledger.sql | 1557927176 | a5d798c38c636d56d1974d8eb4494db46e9fcd8916ebd65d8ac3de325aa9ea5d | restored |
| V6__create_content_domain.sql | 774295554 | 304900fda20821c83a9f3f3a56c9568f4215544158020569bd6f36e9d2412588 | applied |
| V9__create_production_contract.sql | 1434717123 | ad1a8974d010afe54d5215174e1cc9ca8661a0ee30817e52ed122913afbc9957 | applied |
| V10__create_production_discovery.sql | -1986714274 | 83878c9553675f259e14421462f183f7bfb99bcdcfe3d3f4508785fe85debccc | applied |
| V11__preserve_discovery_rechecks.sql | 1375724308 | f124242b3a3ae274528a811a015b375a2f202a9e45d59440fb17e07f9f8a3e32 | applied |
| V12__create_production_stage_result.sql | -194129341 | ddb685a9df80db7adc38d5e1d65eac2d3b3385594b659a37ebaf7555787ec7fc | applied |
| V13__create_production_media.sql | 1655305142 | ef17f6be6104c5a9f46b37e98d696e45c87ac3cf456b740eb653bbe38fdf770c | applied |
| V14__real_production_contract.sql | -1093591635 | d419183b66b0366606f3e13450cbc83423babc8514dbf262dc989828e2ce2433 | applied |
| V15__production_result_ownership.sql | -1743255346 | bbb72cfad8e82df493460e75450bac758ec0176afc45e9690db2e60fc422b0d4 | applied |
| V16__media_cue_review.sql | 941947462 | c483a63c811e62c0e2d51894ca85254e278783eaa8c5ebe68980e817968d2eb9 | applied |
| V17__production_provider_binding.sql | -1690606772 | f17575252bba7828c34dad9e45b17866c51095799cab98c2d57db9a196560179 | applied |
| V18__media_motion_review.sql | -264683112 | 05bd4104191b8161544c0f9bf3fec6f11b60c5c952d2ad0bda6ca6d21ae8d97a | applied |

| 기동 설정 및 권한 파일 | SHA-256 |
|---|---|
| .env.example | 65a23577545bce84c7a380fa7d0d04d5e41ea5caba2e972639a1439c28c5847f |
| backend/src/main/resources/application.yml | c1b577953b11592840711fa1299e6c4cbbfead36ad369481f475254281762aeb |
| backend/src/main/resources/application-local.yml | 5cf0f483b884693455f5097ae8e62639405a39ff662c42784ce29b647ecf8f36 |
| backend/src/main/resources/application-prod.yml | 18441ee2e5ad59df9bd2c86310214bb18557dfd2bf864e6d491ce33b9c6f4b7c |
| infra/mariadb/prod-app-grants.sql | 2d9367de94f5492d15d38472693638bd586030ab0ff45ecaaa86595ed30937f5 |
| frontend/vite.config.ts | d3426c2cb6aab7c51181c9cafe62af39991fb77caac9204bc406dded95dee6f3 |
| backend/build.gradle.kts | 14769345f4621ee2ccfc380631c4964e3d50a99986e35210c619cf1988c537de |
| gradle/libs.versions.toml | 140772f40ac4859e2d6597efc36799d563e2ee032531435f885942137495e089 |

후보 SHA를 받은 뒤 migration·기동 설정·DB 가드·미디어/실행기 설정 및 의존성의 변화 범위를 확인한다. DB migration 파일이나 권한 변화는 해당 복원·적용 검증을, 기동 및 설정 변화는 격리 smoke만 다시 수행할 근거가 된다.

~~~powershell
$Candidate = Read-Host 'Claude가 확정한 최종 후보 SHA'
if ($Candidate -notmatch '^[0-9a-f]{40}$') { throw '전체 SHA를 입력하십시오.' }
git diff --name-status cb2837b8d39efe70019d4df2817d8b79f97ac5ec $Candidate -- backend/src/main/resources backend/src/main/java/com/aistudio/shared/db backend/src/main/java/com/aistudio/production infra/mariadb frontend/vite.config.ts backend/build.gradle.kts gradle .env.example
~~~
