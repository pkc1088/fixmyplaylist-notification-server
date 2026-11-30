package kafka.kafkaService.global.config;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.actuate.autoconfigure.metrics.MeterRegistryCustomizer;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

@Tag("unit")
class MetricsConfigTest {

    @Test
    @DisplayName("metricsCommonTags: UUID 형식의 instance_id 공통 태그를 등록하고 동일 인스턴스 내 일관성을 유지한다")
    void metricsCommonTags_RegistersConsistentUuidInstanceId() {
        MetricsConfig config = new MetricsConfig();
        MeterRegistryCustomizer<MeterRegistry> customizer = config.metricsCommonTags();

        SimpleMeterRegistry registry1 = new SimpleMeterRegistry();
        SimpleMeterRegistry registry2 = new SimpleMeterRegistry();
        customizer.customize(registry1);
        customizer.customize(registry2);

        Counter counter1 = Counter.builder("sample.metric").register(registry1);
        Counter counter2 = Counter.builder("sample.metric").register(registry2);

        String instanceId1 = counter1.getId().getTag("instance_id");
        String instanceId2 = counter2.getId().getTag("instance_id");

        assertThat(instanceId1).isNotBlank();
        assertThatCode(() -> UUID.fromString(instanceId1)).doesNotThrowAnyException();
        assertThat(instanceId1).isEqualTo(instanceId2);
    }
}
