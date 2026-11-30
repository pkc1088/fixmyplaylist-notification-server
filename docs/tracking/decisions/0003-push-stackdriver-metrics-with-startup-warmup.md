### 배경

Cloud Run은 `min-instances=0`, `max-instances=2`, 요청 기반 CPU 스로틀링 환경이다. 인스턴스가 동적으로 생성·소멸해 Pull 모니터링이 부적합하고, 유휴 구간의 CPU 스로틀링 때문에 Stackdriver 초기 gRPC/TLS 연결 및 Metric Descriptor 생성이 타임아웃되었다. 또한 멀티 인스턴스 환경에서 동일 시계열 쓰기 빈도 제한 충돌을 막기 위해 인스턴스별 고유 태그가 필요했다.


### 결정

- Micrometer Stackdriver Registry로 Google Cloud Monitoring에 직접 Push한다.
- 멀티 인스턴스 시계열 충돌 방지를 위한 `instance_id` 공통 태그는 `UUID.randomUUID()`로 생성한다.
- Cloud Run Startup Probe가 CPU가 보장되는 기동 구간에 `PushMeterRegistry`의 protected `publish()`를 리플렉션으로 선제 호출해 초기 연결과 Descriptor 생성을 완료한다.
- `prod` 프로파일에서 `io.micrometer.stackdriver` 로거 레벨을 `ERROR`로 낮춰 유휴 스로틀링 구간의 간헐적 경고 노이즈를 억제한다.


### 대안과 기각 사유

- Prometheus Pull 스크래핑: `min-instances=0`으로 컨테이너가 수시로 종료되어 스크래핑 주기와 맞지 않으며 별도 서버 운영 비용이 든다.
- Cloud Run CPU 상시 할당(`--no-cpu-throttling`): 일 1회 소규모 배치에서 메트릭 전송만 위해 유휴 CPU 비용을 지불하는 것은 비효율적이다.
- GCP 메타데이터 서버(`metadata.google.internal`) HTTP 조회로 `instance_id` 획득: 기동 시 외부 HTTP 호출이 타임아웃되면 인스턴스 자체가 뜨지 못하는 불필요한 부팅 의존성이 생기므로 `UUID.randomUUID()`로 대체하기로 합의했다.


### 결과 및 제약

- 요청 기반 CPU 스로틀링과 `min-instances=0` 비용 구조를 유지하면서 인스턴스별 지표를 수집할 수 있다.
- `PushMeterRegistry#publish` 리플렉션에 의존하므로 Micrometer 업그레이드나 Java 모듈 접근 제한 강화 시 워밍업 동작을 재검증해야 한다.
- 유휴 구간의 간헐적 전송 실패를 허용하고 다음 주기에 복구되는 구조이므로 초 단위 실시간 메트릭 보장에는 적합하지 않다.
- Startup Probe 실패 시 인스턴스가 트래픽 수신 상태로 전환되지 못하므로 `PROBE_WARMUP_SECRET`과 `management.endpoints.warmup.secret`이 항상 일치해야 한다.
