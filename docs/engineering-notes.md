### 구현 및 프레임워크 함정

- `saveToInboxIdempotent` 외부 트랜잭션 중첩
    - 증상: 호출 측에 `@Transactional`을 붙이면 중복 이벤트 수신 시 예외를 잡아도 트랜잭션이 롤백 전용으로 표시되어 `UnexpectedRollbackException`이 발생한다.
    - 원인: 중복 차단이 DB 기본 키 충돌 예외를 잡아 무시하는 방식이므로 바깥 트랜잭션이 열려 있으면 예외 발생 시점에 트랜잭션 전체가 오염된다.
    - 대응: `saveToInboxIdempotent` 호출 경로 상위에 트랜잭션을 열지 않는다.

- `Persistable` 엔티티의 삽입과 갱신 혼용
    - 증상: 애플리케이션이 ID를 직접 할당하는 엔티티에서 `isNew` 판단이 어긋나거나 갱신 경로에 삽입 메서드를 혼용하면 불필요한 선행 `SELECT`와 병합이 발생하거나 기본 키 충돌이 난다.
    - 원인: Spring Data JPA는 ID가 null이 아니면 기존 엔티티로 판단해 `merge`를 실행한다.
    - 대응: `Persistable` 구현을 유지하고 신규 저장은 `save`, 기존 수정은 `update` 경로로 분리해 사용한다.


### 코드만으로 알기 어려운 동작과 의도된 단순화



### 반복 작업 체크리스트

- JPA 엔티티 스키마 변경 시
    - `ddl-auto=none` 설정이므로 코드만 배포하면 운영 환경에서 SQL 오류가 발생한다.
    - `src/test/resources/schema.sql`을 변경된 엔티티 구조에 맞게 갱신하고, 운영 Cloud SQL 반영에 필요한 MySQL DDL을 작업 보고에 포함한다.
    - 단위 테스트로 `*Mapper` 양방향 변환과 `Persistable`의 `isNew` 분기 동작이 유지되는지 확인한다.
