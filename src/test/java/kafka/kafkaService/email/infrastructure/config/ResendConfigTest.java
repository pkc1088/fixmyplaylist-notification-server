package kafka.kafkaService.email.infrastructure.config;

import kafka.kafkaService.email.adapter.out.mail.ResendEmailAdapter;
import kafka.kafkaService.email.application.port.out.EmailPort;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.client.RestClient;
import org.thymeleaf.spring6.SpringTemplateEngine;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("unit")
@ExtendWith(MockitoExtension.class)
class ResendConfigTest {

    @Mock
    private SpringTemplateEngine templateEngine;

    @Test
    @DisplayName("resendEmailAdapter: ResendEmailAdapter 구현체를 생성한다")
    void resendEmailAdapter_CreatesResendEmailAdapter() {
        ResendConfig config = new ResendConfig();

        EmailPort port = config.resendEmailAdapter(
                templateEngine,
                RestClient.builder(),
                "re_test_dummy_key",
                "noreply@example.com"
        );

        assertThat(port).isInstanceOf(ResendEmailAdapter.class);
    }
}
