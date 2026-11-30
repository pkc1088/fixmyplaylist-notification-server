package kafka.kafkaService.email.adapter.out.mail;

import jakarta.mail.Message;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import kafka.kafkaService.email.application.port.out.dto.RecoveryCompletedEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;

import java.time.LocalDateTime;
import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

@Tag("unit")
@ExtendWith(MockitoExtension.class)
class SmtpEmailAdapterTest {

    @Mock
    private JavaMailSender mailSender;

    @Mock
    private SpringTemplateEngine templateEngine;

    @InjectMocks
    private SmtpEmailAdapter adapter;

    private RecoveryCompletedEvent sampleEvent;

    @BeforeEach
    void setUp() {
        sampleEvent = new RecoveryCompletedEvent(
                "evt_smtp_001", "user_1", "tester", "recipient@example.com",
                Collections.emptyList(), Collections.emptyList(), LocalDateTime.of(2026, 3, 1, 9, 0)
        );
    }

    @Test
    @DisplayName("sendRecoveryEmail: 수신자·제목·HTML 본문을 구성해 JavaMailSender로 발송한다")
    void sendRecoveryEmail_BuildsMimeMessageAndSends() throws Exception {
        MimeMessage mimeMessage = new MimeMessage((Session) null);
        given(mailSender.createMimeMessage()).willReturn(mimeMessage);
        given(templateEngine.process(eq("recovery_report"), any(Context.class)))
                .willReturn("<html><body>SMTP Report</body></html>");

        adapter.sendRecoveryEmail(sampleEvent);

        verify(mailSender).send(mimeMessage);
        assertThat(mimeMessage.getRecipients(Message.RecipientType.TO))
                .extracting(Object::toString)
                .containsExactly("recipient@example.com");
        assertThat(mimeMessage.getSubject()).isEqualTo("[FixMyPlaylist] A New Playlist Report");

        ArgumentCaptor<Context> contextCaptor = ArgumentCaptor.forClass(Context.class);
        verify(templateEngine).process(eq("recovery_report"), contextCaptor.capture());
        assertThat(contextCaptor.getValue().getVariable("event")).isEqualTo(sampleEvent);
    }

    @Test
    @DisplayName("sendRecoveryEmail: 메일 발송 실패 예외를 호출자에게 전파한다")
    void sendRecoveryEmail_PropagatesMailException() {
        MimeMessage mimeMessage = new MimeMessage((Session) null);
        given(mailSender.createMimeMessage()).willReturn(mimeMessage);
        given(templateEngine.process(eq("recovery_report"), any(Context.class)))
                .willReturn("<html>Report</html>");
        doThrow(new MailSendException("SMTP down")).when(mailSender).send(mimeMessage);

        assertThatThrownBy(() -> adapter.sendRecoveryEmail(sampleEvent))
                .isInstanceOf(MailSendException.class)
                .hasMessage("SMTP down");
    }
}
