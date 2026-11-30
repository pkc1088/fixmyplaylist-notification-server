### 인증 흐름

- 운영 Cloud Run은 `--no-allow-unauthenticated`로 배포되어 외부 HTTP 요청은 애플리케이션 진입 전 GCP IAM(Cloud Run Invoker) 인증을 통과해야 한다. 예외로 Cloud Run 내부 Startup Probe는 IAM 없이 컨테이너 8080 포트의 워밍업 경로를 직접 호출한다.
- 배치 트리거(`/api/internal/notifications/**`): 기동 시 `notification.secret`이 누락되면 실행이 실패한다. 요청 헤더 `X-Notification-Secret`이 일치할 때만 통과시키며, 누락·불일치 시 `403 Forbidden`으로 즉시 거부하고 요청 URI만 로그에 남긴다.
- 워밍업 프로브(`/api/internal/warmup/{token}`): 기동 시 `management.endpoints.warmup.secret`이 누락되면 실행이 실패한다. 경로 토큰이 일치하지 않으면 `403 Forbidden`으로 거부한다.
- `/actuator/health`는 애플리케이션 시크릿 필터 대상이 아니며 운영 외부 접근은 Cloud Run IAM이 차단한다.
- 인증 검사는 프로파일이나 실행 환경에 따라 약화하거나 건너뛰지 않는다.


### 인가 모델

- 유효한 GCP IAM 권한과 `X-Notification-Secret`을 보유한 호출자(Cloud Scheduler 및 운영자): `/api/internal/notifications/**` 배치 트리거 실행을 허용한다. 역할별 세부 권한 분리는 두지 않는다.
- 유효한 `management.endpoints.warmup.secret` 경로 토큰 보유자(Cloud Run Startup Probe): `GET /api/internal/warmup/{token}` 실행만 허용한다.
- 시크릿 미보유 또는 불일치 호출자: 두 내부 경로 모두 `403 Forbidden`으로 거부한다.
- 금지 규칙
    - 운영 Cloud Run을 `--allow-unauthenticated`로 공개 전환하지 않는다.
    - `/api/internal/notifications/**` 외부 경로에 배치 트리거 기능을 열지 않는다.
    - 인증을 우회하는 임시·테스트용 경로 또는 프로파일 분기를 추가하지 않는다.
    - Actuator 웹 노출 범위를 `health` 외(`env`, `beans`, `heapdump` 등)로 확장하지 않는다.


### 감사 및 로깅 경계

- 필수 기록 대상: `/api/internal/notifications/**` 및 `/api/internal/warmup/**` 인증 실패 시도, 배치 시작·종료, Kafka 적재 건수, 단건 이메일 발송 시도·성공·실패(`eventId` 기준), Kafka 소비·DLQ 전송 실패, DB 상태 갱신 실패, 워밍업 초기 발행 결과.
- 로그 금지 대상: 모든 인증 시크릿·API 키·DB/Kafka 자격 증명·`Authorization` 헤더 값.


### 자격 증명 관리

- 보관 및 주입: 로컬 개발에서는 `.gitignore` 대상인 `application.yml`에만 두고, 테스트 설정에는 더미 값만 기재한다. 운영에서는 GitHub Secrets(`ENV_YML`, `PROBE_WARMUP_SECRET`, `GCP_CREDENTIALS`)로 관리해 배포 시 Cloud Run 런타임 환경 변수와 Startup Probe 경로로 주입하며, 컨테이너 이미지에 설정 파일을 포함하지 않는다.
- 수명 및 교체: 모든 시크릿(`notification.secret`, `management.endpoints.warmup.secret`, `resend.api-key`, DB 계정, Kafka SASL 키, `GCP_CREDENTIALS`)은 자동 만료·로테이션이 없는 정적 키이다. 교체 시 새 키 발급 → GitHub Secrets 갱신 → Cloud Run 재배포 확인 → 기존 키 즉시 폐기 순서로 진행한다.
- `notification.secret`을 교체할 때는 Cloud Scheduler 요청 헤더도 동시에 갱신해야 정기 배치가 `403`으로 중단되지 않는다.


### 민감 데이터 및 외부 전송 정책

- 민감 데이터: `userEmail`, `userName`, `userId`(PII)와 모든 인증 시크릿·외부 연동 키.
- 허용된 외부 전송 경계
    - Resend API: 이메일 발송 목적에 한해 HTTPS로 `userEmail`, `userName`, 복구·정리 내역 HTML, `eventId`를 전송한다.
    - Confluent Cloud Kafka: 적재 실패 원문 JSON을 DLQ 토픽으로 전송한다. 운영은 SASL/TLS를 유지하며 `PLAINTEXT`는 로컬·테스트에 한정한다.
    - Cloud SQL: Cloud SQL Socket Factory 암호화 채널로 인박스 레코드를 저장·갱신한다.
    - Google Cloud Monitoring: 집계 지표와 `instance_id`·`env`·`service` 태그만 전송한다. PII나 `eventId`는 메트릭 태그에 포함하지 않는다.
- 금지 규칙: 승인된 목적지 외 외부 엔드포인트로 사용자 이메일이나 이벤트 페이로드를 전송하지 않으며, 코드·테스트 리소스·문서·로그에 운영 시크릿을 기록하지 않고 코드·테스트 리소스·문서에 실제 운영 사용자 이메일을 하드코딩하지 않는다.
