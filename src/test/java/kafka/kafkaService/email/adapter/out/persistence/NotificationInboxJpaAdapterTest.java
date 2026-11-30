package kafka.kafkaService.email.adapter.out.persistence;

import kafka.kafkaService.email.domain.model.Notification;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

@Tag("unit")
@ExtendWith(MockitoExtension.class)
class NotificationInboxJpaAdapterTest {

    @Mock
    private NotificationInboxSdjRepository repository;

    @Mock
    private NotificationMapper mapper;

    @InjectMocks
    private NotificationInboxJpaAdapter adapter;

    @Test
    @DisplayName("saveIdempotent: 신규 엔티티(isNew=true)로 변환해 saveAndFlush 후 true를 반환한다")
    void saveIdempotent_SavesNewEntityAndReturnsTrue() {
        Notification notification = Notification.create(
                "evt_001", "user_1", "test@example.com", "{\"eventId\":\"evt_001\"}"
        );
        NotificationJpaEntity entity = NotificationJpaEntity.builder()
                .eventId("evt_001")
                .userId("user_1")
                .userEmail("test@example.com")
                .status(Notification.Status.PENDING)
                .payload("{\"eventId\":\"evt_001\"}")
                .retryCount(0)
                .createdAt(notification.getCreatedAt())
                .isNew(true)
                .build();

        given(mapper.toEntity(notification, true)).willReturn(entity);

        boolean result = adapter.saveIdempotent(notification);

        assertThat(result).isTrue();
        verify(mapper).toEntity(notification, true);
        verify(repository).saveAndFlush(entity);
    }

    @Test
    @DisplayName("saveIdempotent: PK 중복으로 DataIntegrityViolationException 발생 시 예외를 삼키고 false를 반환한다")
    void saveIdempotent_ReturnsFalseOnDuplicateKeyViolation() {
        Notification notification = Notification.create(
                "evt_dup", "user_1", "test@example.com", "{\"eventId\":\"evt_dup\"}"
        );
        NotificationJpaEntity entity = NotificationJpaEntity.builder()
                .eventId("evt_dup")
                .isNew(true)
                .build();

        given(mapper.toEntity(notification, true)).willReturn(entity);
        given(repository.saveAndFlush(entity)).willThrow(new DataIntegrityViolationException("Duplicate entry"));

        boolean result = adapter.saveIdempotent(notification);

        assertThat(result).isFalse();
    }

    @Test
    @DisplayName("findPendingOrFailedCandidates: PENDING/FAILED 상태만 조회해 도메인 리스트로 매핑한다")
    void findPendingOrFailedCandidates_QueriesPendingAndFailedAndMapsToDomain() {
        NotificationJpaEntity entity1 = NotificationJpaEntity.builder().eventId("evt_1").build();
        NotificationJpaEntity entity2 = NotificationJpaEntity.builder().eventId("evt_2").build();
        Notification domain1 = Notification.create("evt_1", "u1", "u1@example.com", "{}");
        Notification domain2 = Notification.reconstitute(
                "evt_2", "u2", "u2@example.com", "{}", Notification.Status.FAILED, 1, LocalDateTime.now(), null
        );

        given(repository.findByStatusIn(List.of(Notification.Status.PENDING, Notification.Status.FAILED)))
                .willReturn(List.of(entity1, entity2));
        given(mapper.toDomain(entity1)).willReturn(domain1);
        given(mapper.toDomain(entity2)).willReturn(domain2);

        List<Notification> results = adapter.findPendingOrFailedCandidates();

        assertThat(results).containsExactly(domain1, domain2);
        verify(repository).findByStatusIn(List.of(Notification.Status.PENDING, Notification.Status.FAILED));
    }

    @Test
    @DisplayName("updateNotification: eventId, status, retryCount를 updateStatusDirectly에 그대로 전달한다")
    void updateNotification_CallsUpdateStatusDirectly() {
        Notification notification = Notification.reconstitute(
                "evt_upd", "user_1", "test@example.com", "{}",
                Notification.Status.FAILED, 2, LocalDateTime.now(), LocalDateTime.now()
        );

        adapter.updateNotification(notification);

        verify(repository).updateStatusDirectly("evt_upd", Notification.Status.FAILED, 2);
    }
}
