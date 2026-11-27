### 시스템 토폴로지



### 모듈 맵과 의존 방향

- 기준 패키지는 `kafka.kafkaService.email`이다.
- `adapter.in`: HTTP 진입점과 응답 변환. `port.in` 의존.
- `port.in`: 유스케이스 진입 인터페이스. `domain` 참조.
- `application.service`: 평가 순회와 유스케이스 조율. `port.in` 구현, `port.out`과 `domain` 의존.
- `port.out`: 외부 연동 추상화. `domain` 참조.
- `adapter.out`: DB, Kafka, Qdrant, Gemini, GCS 구현체. `port.out` 구현.
- `domain`: 평가와 참고 사례 모델. JDK와 Lombok 외 의존 없음.
- `infrastructure.config`: 외부 클라이언트와 어댑터 빈 조립, 공통 필터 등록.
- 경계: 어댑터 간 직접 호출을 금지한다. `jakarta.persistence`, Kafka, LangChain4j, Qdrant, GCS 타입은 `adapter.out`과 `infrastructure.config` 밖으로 넘어가지 않는다.


### 대표 실행 흐름




### 외부 의존성과 경계