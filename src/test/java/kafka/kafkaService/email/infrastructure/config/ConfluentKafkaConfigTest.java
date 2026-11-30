package kafka.kafkaService.email.infrastructure.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import kafka.kafkaService.email.adapter.out.kafka.KafkaDlqAdapter;
import kafka.kafkaService.email.adapter.out.kafka.KafkaMessagePullAdapter;
import kafka.kafkaService.email.application.port.out.DlqPort;
import kafka.kafkaService.email.application.port.out.MessagePullPort;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("unit")
@ExtendWith(MockitoExtension.class)
class ConfluentKafkaConfigTest {

    @Mock
    private ConsumerFactory<String, String> consumerFactory;

    @Mock
    private KafkaTemplate<String, String> kafkaTemplate;

    private final ConfluentKafkaConfig config = new ConfluentKafkaConfig();

    @Test
    @DisplayName("recoveryCompletedTopic: KafkaMessagePullAdapter 구현체를 생성한다")
    void recoveryCompletedTopic_CreatesKafkaMessagePullAdapter() {
        MessagePullPort port = config.recoveryCompletedTopic(
                "recovery.completed.event", Duration.ofSeconds(3), 3, consumerFactory, new ObjectMapper()
        );

        assertThat(port).isInstanceOf(KafkaMessagePullAdapter.class);
    }

    @Test
    @DisplayName("recoveryDlqTopic: KafkaDlqAdapter 구현체를 생성한다")
    void recoveryDlqTopic_CreatesKafkaDlqAdapter() {
        DlqPort port = config.recoveryDlqTopic("recovery.dlq.event", kafkaTemplate);

        assertThat(port).isInstanceOf(KafkaDlqAdapter.class);
    }
}
