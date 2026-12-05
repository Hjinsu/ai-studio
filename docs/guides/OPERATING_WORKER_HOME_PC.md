# 집 PC 운영 Worker 최초 등록

회사 PC는 개발·Fake·격리 DB 시험 전용이다. 실제 운영은 집 Windows PC 한 대에서만 한다. 회사 PC에서 만들어진 경로, 사용자, 설치 ID, 활성화 파일, DB를 운영 설정으로 복사하지 않는다. 두 PC의 개발은 각각의 로컬 설정과 DB에서 계속할 수 있다. 회사 PC의 개발·시험 절차는 [로컬 테스트 가이드](LOCAL_TEST_GUIDE.md)를 따른다.

## 운영 배포 승인 뒤 집 PC에서 등록

1. 집 PC의 승인된 운영 MariaDB에서만 승인된 migration과 운영 권한 템플릿을 적용한다. 별도 관리 연결로 `app_installation`에 `PRODUCTION`과 집 PC에서 새로 만든 설치 UUID를 준비한다. 동일한 UUID를 집 PC의 로컬 `ai-studio.installation-id` 설정에 둔다.
2. 집 PC에서 실제 실행할 Claude, Codex, Node, Java 21, FFmpeg 및 ffprobe를 준비한다. 운영 설정에는 집 PC에서 확인한 절대 경로와 CLI·FFmpeg·ffprobe 해시를 넣는다. 교환 폴더, scratch, 캐릭터 및 음원 경로를 각자 설정한다. 등록용 유지관리 연결의 권한과 기존 프로세스·자산 검사 기준은 [로컬 Worker 가이드](LOCAL_WORKER_GUIDE.md)를 따른다.
3. Worker와 유료 발송을 비활성으로 둔 상태에서, 집 PC의 운영 Windows 계정으로 `admin register-worker-pc --login <관리자>`를 실행한다. 대화형 숨은 입력으로 비밀번호를 확인한다. Windows DPAPI 활성화 파일은 집 PC에서 새로 만든다. 운영 인증 정보, DPAPI 파일, API 키, 실제 운영 DB 데이터는 저장소나 GitHub에 올리지 않는다.
4. 백엔드를 시작하고 **시스템 → 운영 Worker**에서 환경 확인 결과를 보고 이번 기동을 확인한다. 재시작할 때마다 새 확인이 필요하다. `admin revoke-worker-pc`는 해당 등록과 기동 확인을 무효화한다.

등록과 철회는 일반 백엔드와 분리한 집 PC 유지관리 연결에서 수행한다. 등록은 `operating_pc_registration`의 INSERT, 철회는 `revoked_at` UPDATE와 설치의 `boot_id` UPDATE가 필요하다. 두 명령 모두 해당 행의 조회와 감사 쓰기 권한이 필요하다. 일반 백엔드는 등록 해시 조회와 `boot_id` 갱신 권한만 사용한다.

`ai-studio.local-worker.cli.{claude,codex,codex-node}-{path,sha256}` 및 `ai-studio.production.media.{ffmpeg,ffprobe}-{path,sha256}`을 운영 PC에 설정한다. `ai-studio.local-worker.activation-file`은 운영 Windows 계정 보호 폴더의 새 파일 경로이고, `ai-studio.local-worker.registration-expires-at`은 합의한 UTC 만료 시각이다. 등록을 갱신할 때는 기존 등록을 먼저 철회한다. 등록 명령 결과를 받지 못하면 DB에 등록이 커밋됐는지와 보호 파일이 만들어졌는지 확인한 뒤 재시도한다.

## 실행 승인 경계

| 승인 | 효과 |
| --- | --- |
| 운영 PC 등록 | 운영 설치·Windows 계정과 실행 환경을 확인할 수 있게 한다. |
| 이번 기동 확인 | 등록된 설치의 현재 백엔드 프로세스만 확인한다. |
| 실행 정책 L1 | 독립 검증된 준비 근거와 유효기간을 바탕으로 요청 하나의 지정 작업을 승인할 수 있게 한다. |
| 실행 정책 L2 | 같은 준비 근거의 L1 성공 후 별도 승인한다. 이후 사용자가 새로 제작을 시작한 요청만 승인된다. |
| 유료 미디어 발송 | 기존 공급자·예약·지출 가드를 별도로 거친다. 기존 3,000원 제작 상한을 적용한다. |

D3의 이용 조건·추가 과금 차단, 구독 확인 및 Windows 격리 근거는 실제 활성화 승인 전에 별도로 검증한다. 운영 앱 계정은 `worker_automation_feature.readiness_sha256`를 읽을 수 있고 쓸 권한은 없다. 독립 검증 및 사용자 승인 후 운영 관리 연결에서 해당 증거를 등록하는 일은 별도 운영 작업이다. 값이 비어 있거나 환경·구독·해시 또는 현재 기동 확인이 유효하지 않으면 REAL launcher가 대기한다.

승인 API는 관리자 세션과 CSRF를 사용한다.

- `GET /api/v1/operating-worker/execution-policy`로 정책과 버전을 조회한다.
- `POST /api/v1/operating-worker/execution-policy`로 현재 버전을 제출한다. L1·L2에는 준비 근거 SHA와 명시 만료 시각을 함께 제출한다. OFF 전환은 기존 활성 grant를 철회한다.
- `POST /api/v1/operating-worker/requests/{id}/single-trial`로 L1 작업 단계, 현재 정책 버전과 만료를 기록한다. 같은 정책 버전에서 다른 요청에 두 번째 L1 grant를 발급할 수 없다. 시작 허가를 받은 L1은 해당 교환·시도·lease에 고정된다.
- `POST /api/v1/operating-worker/requests/{id}/revoke`로 해당 요청의 REAL grant를 철회한다. 이전 grant는 다시 활성화되지 않는다.

승인은 활성 신청에만 적용된다. 실행기가 `begin` 및 직전 재확인, heartbeat, 결과 채택에서 만료·철회·정책 변경·파일 변조를 검사한다. 철회와 OS 프로세스 생성 사이의 짧은 간격은 남으므로, 이미 시작했을 가능성이 있으면 자식을 종료하고 결과 채택을 차단한다. 상태가 불명확한 실행은 기존 수동 확인 및 lease 안전 절차를 따른다.
