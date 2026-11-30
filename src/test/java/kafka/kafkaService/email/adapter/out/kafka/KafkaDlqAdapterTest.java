package kafka.kafkaService.email.adapter.out.kafka;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

@Tag("unit")
@ExtendWith(MockitoExtension.class)
class KafkaDlqAdapterTest {

    private static final String DLQ_TOPIC = "recovery.dlq.event";

    @Mock
    private KafkaTemplate<String, String> kafkaTemplate;

    private KafkaDlqAdapter adapter;

    @BeforeEach
    void setUp() {
        adapter = new KafkaDlqAdapter(kafkaTemplate, DLQ_TOPIC);
    }

    @Test
    @DisplayName("sendToDlq: 원문 메시지를 설정된 DLQ 토픽으로 동기 전송한다")
    void sendToDlq_SendsRawMessageToConfiguredTopic() {
        String rawMessage = "{\"eventId\":\"evt_bad\"}";
        CompletableFuture<SendResult<String, String>> future = CompletableFuture.completedFuture(null);
        given(kafkaTemplate.send(DLQ_TOPIC, rawMessage)).willReturn(future);

        assertThatCode(() -> adapter.sendToDlq(rawMessage))
                .doesNotThrowAnyException();

        verify(kafkaTemplate).send(DLQ_TOPIC, rawMessage);
    }

    @Test
    @DisplayName("sendToDlq: Kafka 전송 Future가 실패하면 RuntimeException으로 감싸 던진다")
    void sendToDlq_ThrowsRuntimeExceptionWhenFutureFails() {
        String rawMessage = "{\"corrupted\":true";
        CompletableFuture<SendResult<String, String>> failedFuture =
                CompletableFuture.failedFuture(new IllegalStateException("Broker unavailable"));
        given(kafkaTemplate.send(DLQ_TOPIC, rawMessage)).willReturn(failedFuture);

        assertThatThrownBy(() -> adapter.sendToDlq(rawMessage))
                .isInstanceOf(RuntimeException.class)
                .hasMessage("Fail to send DLQ message");
    }

    @Test
    @DisplayName("sendToDlq: KafkaTemplate.send 호출 자체가 예외를 던져도 RuntimeException으로 감싸 던진다")
    void sendToDlq_ThrowsRuntimeExceptionWhenSendThrowsImmediately() {
        String rawMessage = "raw-message";
        given(kafkaTemplate.send(DLQ_TOPIC, rawMessage))
                .willThrow(new IllegalStateException("Producer closed"));

        assertThatThrownBy(() -> adapter.sendToDlq(rawMessage))
                .isInstanceOf(RuntimeException.class)
                .hasMessage("Fail to send DLQ message");
    }
}
