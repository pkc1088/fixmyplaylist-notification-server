package kafka.kafkaService.integration.support;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

@TestConfiguration
public class KafkaTestTopicConfig {

    @Bean
    public NewTopic testRecoveryCompletedTopic(
            @Value("${app.kafka.topic.recovery-completed}") String topicName
    ) {
        return new NewTopic(topicName, 1, (short) 1);
    }

    @Bean
    public NewTopic testRecoveryDlqTopic(
            @Value("${app.kafka.topic.recovery-dlq}") String dlqTopicName
    ) {
        return new NewTopic(dlqTopicName, 1, (short) 1);
    }
}