package kafka.kafkaService.email.adapter.out.mail;

import kafka.kafkaService.email.application.port.out.dto.RecoveryCompletedEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;

import java.time.LocalDateTime;
import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

@Tag("unit")
@ExtendWith(MockitoExtension.class)
class ResendEmailAdapterTest {

    private static final String RESEND_URL = "https://api.resend.com/emails";
    private static final String DUMMY_API_KEY = "re_test_dummy_key";
    private static final String FROM_EMAIL = "noreply@example.com";

    @Mock
    private SpringTemplateEngine templateEngine;

    private MockRestServiceServer mockServer;
    private ResendEmailAdapter adapter;
    private RecoveryCompletedEvent sampleEvent;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        mockServer = MockRestServiceServer.bindTo(builder).build();
        adapter = new ResendEmailAdapter(templateEngine, builder.build(), DUMMY_API_KEY, FROM_EMAIL);

        sampleEvent = new RecoveryCompletedEvent(
                "evt_resend_001", "user_1", "tester", "recipient@example.com",
                Collections.emptyList(), Collections.emptyList(), LocalDateTime.of(2026, 3, 1, 9, 0)
        );
    }

    @Test
    @DisplayName("200 OK 응답: 인증·Idempotency-Key 헤더와 렌더링된 HTML 본문을 Resend API로 전송한다")
    void sendRecoveryEmail_SucceedsOn200JsonResponse() {
        given(templateEngine.process(eq("recovery_report"), any(Context.class)))
                .willReturn("<html><body>Report</body></html>");

        mockServer.expect(requestTo(RESEND_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer " + DUMMY_API_KEY))
                .andExpect(header("Idempotency-Key", "evt_resend_001"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.from").value(FROM_EMAIL))
                .andExpect(jsonPath("$.to[0]").value("recipient@example.com"))
                .andExpect(jsonPath("$.subject").value("A New Playlist Report"))
                .andExpect(jsonPath("$.html").value("<html><body>Report</body></html>"))
                .andRespond(withSuccess("{\"id\":\"re_msg_12345\"}", MediaType.APPLICATION_JSON));

        assertThatCode(() -> adapter.sendRecoveryEmail(sampleEvent))
                .doesNotThrowAnyException();

        mockServer.verify();
        ArgumentCaptor<Context> contextCaptor = ArgumentCaptor.forClass(Context.class);
        verify(templateEngine).process(eq("recovery_report"), contextCaptor.capture());
        assertThat(contextCaptor.getValue().getVariable("event")).isEqualTo(sampleEvent);
    }

    @Test
    @DisplayName("4xx 오류 응답(422): 오류 JSON 본문을 포함한 RuntimeException을 던진다")
    void sendRecoveryEmail_ThrowsRuntimeExceptionOn4xxErrorJson() {
        String errorJson = "{\"statusCode\":422,\"name\":\"validation_error\",\"message\":\"Invalid recipient\"}";
        given(templateEngine.process(eq("recovery_report"), any(Context.class)))
                .willReturn("<html>Report</html>");

        mockServer.expect(requestTo(RESEND_URL))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.UNPROCESSABLE_ENTITY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(errorJson));

        assertThatThrownBy(() -> adapter.sendRecoveryEmail(sampleEvent))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining(errorJson);

        mockServer.verify();
    }

    @Test
    @DisplayName("5xx 오류 응답(500): 오류 JSON 본문을 포함한 RuntimeException을 던진다")
    void sendRecoveryEmail_ThrowsRuntimeExceptionOn5xxErrorJson() {
        String errorJson = "{\"statusCode\":500,\"name\":\"application_error\",\"message\":\"Internal Server Error\"}";
        given(templateEngine.process(eq("recovery_report"), any(Context.class)))
                .willReturn("<html>Report</html>");

        mockServer.expect(requestTo(RESEND_URL))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(errorJson));

        assertThatThrownBy(() -> adapter.sendRecoveryEmail(sampleEvent))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining(errorJson);

        mockServer.verify();
    }
}
