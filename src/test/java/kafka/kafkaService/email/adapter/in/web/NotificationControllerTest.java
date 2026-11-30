package kafka.kafkaService.email.adapter.in.web;

import kafka.kafkaService.email.application.port.in.NotificationUseCase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Tag("unit")
@ExtendWith(MockitoExtension.class)
class NotificationControllerTest {

    @Mock
    private NotificationUseCase notificationUseCase;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        NotificationController controller = new NotificationController(notificationUseCase);
        mockMvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    @Test
    @DisplayName("POST /api/internal/notifications/recovery-completed: 처리 건수를 포함한 200 OK 응답을 반환한다")
    void handleRecoveryEvent_ReturnsOkWithProcessedCount() throws Exception {
        given(notificationUseCase.processNotifications()).willReturn(7);

        mockMvc.perform(post("/api/internal/notifications/recovery-completed"))
                .andExpect(status().isOk())
                .andExpect(content().string("Successfully processed and sent 7 emails."));

        verify(notificationUseCase).processNotifications();
    }

    @Test
    @DisplayName("POST /api/internal/notifications/recovery-completed: 처리 대상이 0건이어도 200 OK를 반환한다")
    void handleRecoveryEvent_ReturnsOkWhenZeroProcessed() throws Exception {
        given(notificationUseCase.processNotifications()).willReturn(0);

        mockMvc.perform(post("/api/internal/notifications/recovery-completed"))
                .andExpect(status().isOk())
                .andExpect(content().string("Successfully processed and sent 0 emails."));

        verify(notificationUseCase).processNotifications();
    }
}
