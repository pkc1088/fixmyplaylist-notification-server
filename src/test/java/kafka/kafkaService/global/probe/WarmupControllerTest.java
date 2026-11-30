package kafka.kafkaService.global.probe;

import io.micrometer.core.instrument.Clock;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.core.instrument.step.StepMeterRegistry;
import io.micrometer.core.instrument.step.StepRegistryConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("unit")
class WarmupControllerTest {

    private static final String VALID_TOKEN = "dummy-warmup-secret";

    @Test
    @DisplayName("토큰이 불일치하면 publish를 호출하지 않고 403 Forbidden(빈 본문)을 반환한다")
    void warmup_ReturnsForbiddenWhenTokenDoesNotMatch() {
        StubPushMeterRegistry registry = new StubPushMeterRegistry(false);
        try {
            WarmupController controller = new WarmupController(registry, VALID_TOKEN);

            ResponseEntity<String> response = controller.warmup("invalid-token");

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(response.getBody()).isNull();
            assertThat(registry.publishCallCount.get()).isZero();
        } finally {
            registry.close();
        }
    }

    @Test
    @DisplayName("토큰이 null이면 403 Forbidden(빈 본문)을 반환한다")
    void warmup_ReturnsForbiddenWhenTokenIsNull() {
        StubPushMeterRegistry registry = new StubPushMeterRegistry(false);
        try {
            WarmupController controller = new WarmupController(registry, VALID_TOKEN);

            ResponseEntity<String> response = controller.warmup(null);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(response.getBody()).isNull();
            assertThat(registry.publishCallCount.get()).isZero();
        } finally {
            registry.close();
        }
    }

    @Test
    @DisplayName("유효한 토큰과 PushMeterRegistry: 초기 publish()를 호출하고 200 OK를 반환한다")
    void warmup_InvokesPublishAndReturnsOkForPushMeterRegistry() {
        StubPushMeterRegistry registry = new StubPushMeterRegistry(false);
        try {
            WarmupController controller = new WarmupController(registry, VALID_TOKEN);

            ResponseEntity<String> response = controller.warmup(VALID_TOKEN);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(response.getBody()).isEqualTo("Noti Server Warmup completed");
            assertThat(registry.publishCallCount.get()).isEqualTo(1);
        } finally {
            registry.close();
        }
    }

    @Test
    @DisplayName("유효한 토큰이지만 publish() 실행 중 예외가 발생하면 500 Internal Server Error(빈 본문)를 반환한다")
    void warmup_ReturnsInternalServerErrorWhenPublishFails() {
        StubPushMeterRegistry registry = new StubPushMeterRegistry(true);
        try {
            WarmupController controller = new WarmupController(registry, VALID_TOKEN);

            ResponseEntity<String> response = controller.warmup(VALID_TOKEN);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
            assertThat(response.getBody()).isNull();
            assertThat(registry.publishCallCount.get()).isEqualTo(1);
        } finally {
            registry.close();
        }
    }

    @Test
    @DisplayName("PushMeterRegistry가 아닌 MeterRegistry에서는 publish 호출을 생략하고 200 OK를 반환한다")
    void warmup_ReturnsOkWithoutPublishForNonPushMeterRegistry() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        WarmupController controller = new WarmupController(registry, VALID_TOKEN);

        ResponseEntity<String> response = controller.warmup(VALID_TOKEN);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isEqualTo("Noti Server Warmup completed");
    }

    private static final class StubPushMeterRegistry extends StepMeterRegistry {
        private final boolean failOnPublish;
        final AtomicInteger publishCallCount = new AtomicInteger(0);

        StubPushMeterRegistry(boolean failOnPublish) {
            super(new StepRegistryConfig() {
                @Override
                public String prefix() {
                    return "stub";
                }

                @Override
                public String get(String key) {
                    return null;
                }

                @Override
                public boolean enabled() {
                    return false;
                }
            }, Clock.SYSTEM);
            this.failOnPublish = failOnPublish;
        }

        @Override
        protected void publish() {
            publishCallCount.incrementAndGet();
            if (failOnPublish) {
                throw new IllegalStateException("Simulated Stackdriver push failure");
            }
        }

        @Override
        protected TimeUnit getBaseTimeUnit() {
            return TimeUnit.MILLISECONDS;
        }
    }
}
