package kafka.kafkaService.email.adapter.out.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("unit")
class MicrometerMetricsAdapterTest {

    private SimpleMeterRegistry registry;
    private MicrometerMetricsAdapter adapter;

    @BeforeEach
    void setUp() {
        registry = new SimpleMeterRegistry();
        adapter = new MicrometerMetricsAdapter(registry);
    }

    @Test
    @DisplayName("최초 시도 메트릭: 배치 크기·성공·실패가 계약된 이름과 태그로 기록된다")
    void initialMetrics_RecordWithContractNamesAndTags() {
        adapter.recordBatchSize(5);
        adapter.recordSuccess();
        adapter.recordSuccess();
        adapter.recordFail();

        DistributionSummary batchSummary = registry.find("notification.init.batch.size").summary();
        Counter successCounter = registry.find("notification.init.result").tag("outcome", "success").counter();
        Counter failCounter = registry.find("notification.init.result").tag("outcome", "fail").counter();

        assertThat(batchSummary).isNotNull();
        assertThat(batchSummary.count()).isEqualTo(1L);
        assertThat(batchSummary.totalAmount()).isEqualTo(5.0);

        assertThat(successCounter).isNotNull();
        assertThat(successCounter.count()).isEqualTo(2.0);

        assertThat(failCounter).isNotNull();
        assertThat(failCounter.count()).isEqualTo(1.0);
    }

    @Test
    @DisplayName("재시도 메트릭: 배치 크기·성공·실패·DEAD가 계약된 이름과 태그로 기록된다")
    void retryMetrics_RecordWithContractNamesAndTags() {
        adapter.recordRetryBatchSize(3);
        adapter.recordRetrySuccess();
        adapter.recordRetryFail();
        adapter.recordFinalizeDead();

        DistributionSummary retrySummary = registry.find("notification.retry.batch.size").summary();
        Counter retrySuccess = registry.find("notification.retry.result").tag("outcome", "success").counter();
        Counter retryFail = registry.find("notification.retry.result").tag("outcome", "fail").counter();
        Counter deadCounter = registry.find("notification.retry.result").tag("outcome", "dead").counter();

        assertThat(retrySummary).isNotNull();
        assertThat(retrySummary.count()).isEqualTo(1L);
        assertThat(retrySummary.totalAmount()).isEqualTo(3.0);

        assertThat(retrySuccess).isNotNull();
        assertThat(retrySuccess.count()).isEqualTo(1.0);

        assertThat(retryFail).isNotNull();
        assertThat(retryFail.count()).isEqualTo(1.0);

        assertThat(deadCounter).isNotNull();
        assertThat(deadCounter.count()).isEqualTo(1.0);
    }

    @Test
    @DisplayName("보안 경계: 등록된 모든 메트릭 태그에 PII(userEmail, userId)나 eventId가 포함되지 않는다")
    void registeredMeters_DoNotExposePiiOrEventIdTags() {
        for (Meter meter : registry.getMeters()) {
            assertThat(meter.getId().getTag("userEmail")).isNull();
            assertThat(meter.getId().getTag("userId")).isNull();
            assertThat(meter.getId().getTag("eventId")).isNull();
        }
    }
}
