package kafka.kafkaService.email.adapter.out.persistence;

import kafka.kafkaService.email.domain.model.Notification;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("unit")
class NotificationMapperTest {

    private final NotificationMapper mapper = new NotificationMapper();

    @Test
    @DisplayName("toEntity: 도메인 모델을 JPA 엔티티로 변환하며 isNew 플래그를 반영한다")
    void toEntity_MapsAllFieldsAndIsNewFlag() {
        LocalDateTime createdAt = LocalDateTime.of(2026, 2, 1, 9, 0);
        LocalDateTime updatedAt = LocalDateTime.of(2026, 2, 2, 9, 0);
        Notification domain = Notification.reconstitute(
                "evt_100", "user_100", "test@example.com", "{\"eventId\":\"evt_100\"}",
                Notification.Status.FAILED, 1, createdAt, updatedAt
        );

        NotificationJpaEntity newEntity = mapper.toEntity(domain, true);
        NotificationJpaEntity existingEntity = mapper.toEntity(domain, false);

        assertThat(newEntity.getEventId()).isEqualTo("evt_100");
        assertThat(newEntity.getId()).isEqualTo("evt_100");
        assertThat(newEntity.getUserId()).isEqualTo("user_100");
        assertThat(newEntity.getUserEmail()).isEqualTo("test@example.com");
        assertThat(newEntity.getPayload()).isEqualTo("{\"eventId\":\"evt_100\"}");
        assertThat(newEntity.getStatus()).isEqualTo(Notification.Status.FAILED);
        assertThat(newEntity.getRetryCount()).isEqualTo(1);
        assertThat(newEntity.getCreatedAt()).isEqualTo(createdAt);
        assertThat(newEntity.getUpdatedAt()).isEqualTo(updatedAt);
        assertThat(newEntity.isNew()).isTrue();

        assertThat(existingEntity.isNew()).isFalse();
    }

    @Test
    @DisplayName("toEntity: null 입력 시 null을 반환한다")
    void toEntity_ReturnsNullWhenDomainIsNull() {
        assertThat(mapper.toEntity(null, true)).isNull();
    }

    @Test
    @DisplayName("toDomain: JPA 엔티티를 도메인 모델로 정확히 복원한다")
    void toDomain_RestoresAllFields() {
        LocalDateTime createdAt = LocalDateTime.of(2026, 2, 1, 9, 0);
        LocalDateTime updatedAt = LocalDateTime.of(2026, 2, 2, 9, 0);
        NotificationJpaEntity entity = NotificationJpaEntity.builder()
                .eventId("evt_200")
                .userId("user_200")
                .userEmail("user200@example.com")
                .status(Notification.Status.DEAD)
                .payload("{\"eventId\":\"evt_200\"}")
                .retryCount(2)
                .createdAt(createdAt)
                .updatedAt(updatedAt)
                .isNew(false)
                .build();

        Notification domain = mapper.toDomain(entity);

        assertThat(domain.getEventId()).isEqualTo("evt_200");
        assertThat(domain.getUserId()).isEqualTo("user_200");
        assertThat(domain.getUserEmail()).isEqualTo("user200@example.com");
        assertThat(domain.getStatus()).isEqualTo(Notification.Status.DEAD);
        assertThat(domain.getPayload()).isEqualTo("{\"eventId\":\"evt_200\"}");
        assertThat(domain.getRetryCount()).isEqualTo(2);
        assertThat(domain.getCreatedAt()).isEqualTo(createdAt);
        assertThat(domain.getUpdatedAt()).isEqualTo(updatedAt);
    }

    @Test
    @DisplayName("toDomain: null 입력 시 null을 반환한다")
    void toDomain_ReturnsNullWhenEntityIsNull() {
        assertThat(mapper.toDomain(null)).isNull();
    }

    @Test
    @DisplayName("양방향 변환(domain -> entity -> domain) 시 모든 속성이 보존된다")
    void roundTrip_PreservesAllFields() {
        Notification original = Notification.create(
                "evt_rt", "user_rt", "rt@example.com", "{\"eventId\":\"evt_rt\"}"
        );

        Notification restored = mapper.toDomain(mapper.toEntity(original, true));

        assertThat(restored)
                .usingRecursiveComparison()
                .isEqualTo(original);
    }
}
