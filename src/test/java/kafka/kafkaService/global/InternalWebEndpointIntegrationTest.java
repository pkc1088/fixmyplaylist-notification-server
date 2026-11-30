package kafka.kafkaService.global;

import io.micrometer.core.instrument.MeterRegistry;
import kafka.kafkaService.email.adapter.out.mail.ResendEmailAdapter;
import kafka.kafkaService.email.application.port.in.NotificationUseCase;
import kafka.kafkaService.email.application.port.out.EmailPort;
import kafka.kafkaService.email.application.port.out.dto.RecoveryCompletedEvent;
import kafka.kafkaService.support.IntegrationTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Tag("integration")
@AutoConfigureMockMvc
@TestPropertySource(properties = "management.health.mail.enabled=false")
@DisplayName("실제 스프링 컨텍스트 조립·내부 보안 필터·워밍업/Actuator 엔드포인트·Thymeleaf 템플릿 통합 테스트")
class InternalWebEndpointIntegrationTest extends IntegrationTestSupport {

    @Value("${management.endpoints.warmup.secret}")
    private String warmupSecret;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ApplicationContext applicationContext;

    @Autowired
    private NotificationUseCase notificationUseCase;

    @Autowired
    private MeterRegistry meterRegistry;

    @Autowired
    private SpringTemplateEngine templateEngine;

    @Test
    @DisplayName("실제 빈 조립: 다중 EmailPort 공존 환경에서 resendEmailAdapter 프록시가 정상 조립되고 MetricsConfig 공통 태그가 적용된다")
    void contextWiring_AssemblesRealResendEmailAdapterAndMetricsCommonTags() {
        assertThat(notificationUseCase).isNotNull();
        assertThat(applicationContext.getBeansOfType(EmailPort.class))
                .containsKeys("resendEmailAdapter", "smtpEmailAdapter");

        EmailPort resendBean = applicationContext.getBean("resendEmailAdapter", EmailPort.class);
        assertThat(AopUtils.isAopProxy(resendBean)).isTrue();
        assertThat((Object) AopTestUtils.getTargetObject(resendBean))
                .isInstanceOf(ResendEmailAdapter.class);

        String instanceIdTag = meterRegistry.get("notification.init.result")
                .tag("outcome", "success")
                .counter()
                .getId()
                .getTag("instance_id");
        assertThat(instanceIdTag).isNotBlank();
    }

    @Test
    @DisplayName("NotificationSecretFilter: 시크릿 헤더가 누락되거나 불일치하면 403 Forbidden과 Invalid Secret Key를 반환한다")
    void notificationEndpoint_RejectsMissingOrInvalidSecretHeaderWith403() throws Exception {
        mockMvc.perform(post("/api/internal/notifications/recovery-completed"))
                .andExpect(status().isForbidden())
                .andExpect(content().string("Invalid Secret Key"));

        mockMvc.perform(post("/api/internal/notifications/recovery-completed")
                        .header("X-Notification-Secret", "wrong-secret-value"))
                .andExpect(status().isForbidden())
                .andExpect(content().string("Invalid Secret Key"));
    }

    @Test
    @DisplayName("WarmupController: 경로 토큰 불일치 시 403(빈 본문), 일치 시 200 OK를 반환한다")
    void warmupEndpoint_EnforcesPathTokenAndReturns200WhenValid() throws Exception {
        mockMvc.perform(get("/api/internal/warmup/invalid-token"))
                .andExpect(status().isForbidden())
                .andExpect(content().string(""));

        mockMvc.perform(get("/api/internal/warmup/{token}", warmupSecret))
                .andExpect(status().isOk())
                .andExpect(content().string("Noti Server Warmup completed"));
    }

    @Test
    @DisplayName("Actuator 노출 경계: /actuator/health는 시크릿 없이 200 UP을 반환하고 민감 엔드포인트(env, beans)는 비노출(404)이다")
    void actuatorEndpoints_ExposeHealthWithoutSecretAndHideSensitiveEndpoints() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));

        mockMvc.perform(get("/actuator/env"))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/actuator/beans"))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("Thymeleaf recovery_report.html: 복구 항목은 영상 제목, 클린업 항목은 targetVideoId를 렌더링하고 빈 목록도 안전하게 처리한다")
    void thymeleafTemplate_RendersRecoveryReportWithItemsAndEmptyLists() {
        RecoveryCompletedEvent richEvent = new RecoveryCompletedEvent(
                "evt-tpl-1",
                "user-1",
                "테스트유저",
                "tpl@example.com",
                List.of(new RecoveryCompletedEvent.RecoveryDetail(
                        "PL-1", "old-id-1", "삭제된 원곡 제목", "new-id-1", "복구된 대체 제목"
                )),
                List.of(new RecoveryCompletedEvent.CleanupDetail(
                        "PL-2", "cleanup-video-id-999", "클린업 영상 제목은 미출력"
                )),
                LocalDateTime.of(2026, 4, 1, 9, 0, 0)
        );

        Context richContext = new Context();
        richContext.setVariable("event", richEvent);
        String richHtml = templateEngine.process("recovery_report", richContext);

        assertThat(richHtml)
                .contains("테스트유저")
                .contains("2026-04-01")
                .contains("Recovered Items")
                .contains("삭제된 원곡 제목")
                .contains("복구된 대체 제목")
                .contains("Cleaned-up Items")
                .contains("cleanup-video-id-999")
                .doesNotContain("클린업 영상 제목은 미출력");

        RecoveryCompletedEvent emptyEvent = new RecoveryCompletedEvent(
                "evt-tpl-empty",
                "user-2",
                "빈목록유저",
                "empty@example.com",
                Collections.emptyList(),
                Collections.emptyList(),
                LocalDateTime.of(2026, 4, 2, 9, 0, 0)
        );

        Context emptyContext = new Context();
        emptyContext.setVariable("event", emptyEvent);
        String emptyHtml = templateEngine.process("recovery_report", emptyContext);

        assertThat(emptyHtml)
                .contains("빈목록유저")
                .contains("2026-04-02")
                .doesNotContain("Recovered Items")
                .doesNotContain("Cleaned-up Items");
    }
}
