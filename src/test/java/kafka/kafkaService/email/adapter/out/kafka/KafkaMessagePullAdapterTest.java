package kafka.kafkaService.email.adapter.out.kafka;

import com.fasterxml.jackson.databind.ObjectMapper;
import kafka.kafkaService.email.application.port.out.EventProcessor;
import kafka.kafkaService.email.application.port.out.dto.RecoveryCompletedEvent;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.ConsumerFactory;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@Tag("unit")
@ExtendWith(MockitoExtension.class)
class KafkaMessagePullAdapterTest {

    private static final String TOPIC = "recovery.completed.event";

    @Mock
    private ConsumerFactory<String, String> consumerFactory;

    @Mock
    private Consumer<String, String> consumer;

    @Mock
    private EventProcessor processor;

    private ObjectMapper objectMapper;
    private KafkaMessagePullAdapter adapter;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper().findAndRegisterModules();
        adapter = new KafkaMessagePullAdapter(consumerFactory, objectMapper, TOPIC, Duration.ofSeconds(3), 3);
    }

    @Test
    @DisplayName("정상 폴링: 레코드를 역직렬화해 처리하고 배치 단위 commitSync 후 빈 폴링 3회 시 종료한다")
    void pullAndProcess_ProcessesRecordsCommitsSyncAndStopsAfterThreeEmptyPolls() throws Exception {
        String validJson = sampleEventJson("evt_1");
        ConsumerRecords<String, String> batch = recordsOf(
                new ConsumerRecord<>(TOPIC, 0, 0L, "evt_1", validJson)
        );
        ConsumerRecords<String, String> empty = ConsumerRecords.empty();

        given(consumerFactory.createConsumer()).willReturn(consumer);
        given(consumer.poll(Duration.ofSeconds(3)))
                .willReturn(batch)
                .willReturn(empty)
                .willReturn(empty)
                .willReturn(empty);

        int count = adapter.pullAndProcess(processor);

        assertThat(count).isEqualTo(1);
        verify(consumer).subscribe(Collections.singletonList(TOPIC));

        ArgumentCaptor<RecoveryCompletedEvent> captor = ArgumentCaptor.forClass(RecoveryCompletedEvent.class);
        verify(processor).process(captor.capture());
        assertThat(captor.getValue().eventId()).isEqualTo("evt_1");
        assertThat(captor.getValue().userEmail()).isEqualTo("test@example.com");

        verify(processor, never()).onFail(any());
        verify(consumer, times(1)).commitSync();
        verify(consumer, times(4)).poll(Duration.ofSeconds(3));
        verify(consumer).close();
    }

    @Test
    @DisplayName("빈 폴링 카운터 리셋: 빈 폴링 2회 후 레코드가 도착하면 카운터가 초기화되어 이후 빈 폴링 3회까지 계속 소비한다")
    void pullAndProcess_ResetsEmptyPollCountWhenRecordsArrive() throws Exception {
        ConsumerRecords<String, String> empty = ConsumerRecords.empty();
        ConsumerRecords<String, String> batch = recordsOf(
                new ConsumerRecord<>(TOPIC, 0, 5L, "evt_late", sampleEventJson("evt_late"))
        );

        given(consumerFactory.createConsumer()).willReturn(consumer);
        given(consumer.poll(Duration.ofSeconds(3)))
                .willReturn(empty)
                .willReturn(empty)
                .willReturn(batch)
                .willReturn(empty)
                .willReturn(empty)
                .willReturn(empty);

        int count = adapter.pullAndProcess(processor);

        assertThat(count).isEqualTo(1);
        verify(consumer, times(6)).poll(Duration.ofSeconds(3));
        verify(consumer, times(1)).commitSync();
        verify(consumer).close();
    }

    @Test
    @DisplayName("역직렬화 실패 레코드: onFail에 원문을 전달하고 같은 배치의 정상 레코드는 계속 처리 후 커밋한다")
    void pullAndProcess_MalformedJsonDelegatesToOnFailAndContinuesBatch() throws Exception {
        String malformed = "{invalid-json";
        String valid = sampleEventJson("evt_ok");
        ConsumerRecords<String, String> batch = recordsOf(
                new ConsumerRecord<>(TOPIC, 0, 0L, null, malformed),
                new ConsumerRecord<>(TOPIC, 0, 1L, "evt_ok", valid)
        );
        ConsumerRecords<String, String> empty = ConsumerRecords.empty();

        given(consumerFactory.createConsumer()).willReturn(consumer);
        given(consumer.poll(Duration.ofSeconds(3)))
                .willReturn(batch)
                .willReturn(empty)
                .willReturn(empty)
                .willReturn(empty);

        int count = adapter.pullAndProcess(processor);

        assertThat(count).isEqualTo(1);
        verify(processor).onFail(malformed);
        verify(processor, times(1)).process(any(RecoveryCompletedEvent.class));
        verify(consumer, times(1)).commitSync();
        verify(consumer).close();
    }

    @Test
    @DisplayName("process 콜백 예외: 적재 실패 시 원문을 onFail로 위임하고 처리 건수를 증가시키지 않는다")
    void pullAndProcess_ProcessorExceptionDelegatesRawValueToOnFail() throws Exception {
        String valid = sampleEventJson("evt_db_fail");
        ConsumerRecords<String, String> batch = recordsOf(
                new ConsumerRecord<>(TOPIC, 0, 10L, "evt_db_fail", valid)
        );
        ConsumerRecords<String, String> empty = ConsumerRecords.empty();

        given(consumerFactory.createConsumer()).willReturn(consumer);
        given(consumer.poll(Duration.ofSeconds(3)))
                .willReturn(batch)
                .willReturn(empty)
                .willReturn(empty)
                .willReturn(empty);
        doThrow(new RuntimeException("DB write failed")).when(processor).process(any(RecoveryCompletedEvent.class));

        int count = adapter.pullAndProcess(processor);

        assertThat(count).isZero();
        verify(processor).onFail(valid);
        verify(consumer, times(1)).commitSync();
        verify(consumer).close();
    }

    @Test
    @DisplayName("DLQ 전송(onFail)까지 실패: 해당 배치의 commitSync를 호출하지 않고 중단해 오프셋을 보존한다")
    void pullAndProcess_DlqFailureAbortsWithoutCommitSync() {
        String malformed = "{corrupted";
        ConsumerRecords<String, String> batch = recordsOf(
                new ConsumerRecord<>(TOPIC, 0, 0L, null, malformed)
        );

        given(consumerFactory.createConsumer()).willReturn(consumer);
        given(consumer.poll(Duration.ofSeconds(3))).willReturn(batch);
        doThrow(new RuntimeException("Fail to send DLQ message")).when(processor).onFail(malformed);

        int count = adapter.pullAndProcess(processor);

        assertThat(count).isZero();
        verify(consumer, never()).commitSync();
        verify(consumer).close();
    }

    @Test
    @DisplayName("컨슈머 생성 실패: 예외를 삼키고 0건을 반환한다")
    void pullAndProcess_ConsumerCreationFailureReturnsZero() {
        given(consumerFactory.createConsumer()).willThrow(new RuntimeException("Kafka unreachable"));

        int count = adapter.pullAndProcess(processor);

        assertThat(count).isZero();
    }

    @Test
    @DisplayName("커스텀 폴링 설정: 주입된 pollTimeout과 maxEmptyPolls 기준으로 폴링하고 종료한다")
    void pullAndProcess_UsesConfiguredPollTimeoutAndMaxEmptyPolls() {
        Duration customTimeout = Duration.ofMillis(500);
        KafkaMessagePullAdapter customAdapter = new KafkaMessagePullAdapter(
                consumerFactory, objectMapper, TOPIC, customTimeout, 2
        );
        ConsumerRecords<String, String> empty = ConsumerRecords.empty();

        given(consumerFactory.createConsumer()).willReturn(consumer);
        given(consumer.poll(customTimeout)).willReturn(empty).willReturn(empty);

        int count = customAdapter.pullAndProcess(processor);

        assertThat(count).isZero();
        verify(consumer, times(2)).poll(customTimeout);
        verify(consumer, never()).commitSync();
        verify(consumer).close();
    }

    private String sampleEventJson(String eventId) throws Exception {
        RecoveryCompletedEvent event = new RecoveryCompletedEvent(
                eventId, "user_1", "tester", "test@example.com",
                Collections.emptyList(), Collections.emptyList(),
                LocalDateTime.of(2026, 3, 1, 12, 0)
        );
        return objectMapper.writeValueAsString(event);
    }

    @SafeVarargs
    private final ConsumerRecords<String, String> recordsOf(ConsumerRecord<String, String>... records) {
        TopicPartition partition = new TopicPartition(TOPIC, 0);
        return new ConsumerRecords<>(Map.of(partition, List.of(records)));
    }
}
