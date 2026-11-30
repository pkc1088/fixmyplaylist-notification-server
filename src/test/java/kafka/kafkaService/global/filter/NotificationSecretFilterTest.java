package kafka.kafkaService.global.filter;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@Tag("unit")
@ExtendWith(MockitoExtension.class)
class NotificationSecretFilterTest {

    private static final String EXPECTED_SECRET = "dummy-notification-secret";

    @Mock
    private FilterChain filterChain;

    private NotificationSecretFilter filter;

    @BeforeEach
    void setUp() {
        filter = new NotificationSecretFilter(EXPECTED_SECRET);
    }

    @Test
    @DisplayName("보호 경로(/api/internal/notifications/**)에 유효한 시크릿 헤더가 있으면 필터 체인을 통과한다")
    void doFilter_AllowsProtectedUriWithValidSecret() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/internal/notifications/recovery-completed");
        request.addHeader("X-Notification-Secret", EXPECTED_SECRET);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
        assertThat(response.getStatus()).isEqualTo(HttpStatus.OK.value());
    }

    @Test
    @DisplayName("보호 경로에 시크릿 헤더가 누락되면 403 Forbidden과 Invalid Secret Key를 반환하고 체인을 중단한다")
    void doFilter_RejectsProtectedUriWithMissingSecret() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/internal/notifications/recovery-completed");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, filterChain);

        verify(filterChain, never()).doFilter(request, response);
        assertThat(response.getStatus()).isEqualTo(HttpStatus.FORBIDDEN.value());
        assertThat(response.getContentAsString()).isEqualTo("Invalid Secret Key");
    }

    @Test
    @DisplayName("보호 경로에 잘못된 시크릿 헤더가 전달되면 403 Forbidden을 반환하고 체인을 중단한다")
    void doFilter_RejectsProtectedUriWithWrongSecret() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/internal/notifications/recovery-completed");
        request.addHeader("X-Notification-Secret", "wrong-secret");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, filterChain);

        verify(filterChain, never()).doFilter(request, response);
        assertThat(response.getStatus()).isEqualTo(HttpStatus.FORBIDDEN.value());
        assertThat(response.getContentAsString()).isEqualTo("Invalid Secret Key");
    }

    @Test
    @DisplayName("비보호 경로(/api/internal/warmup, /actuator/health)는 시크릿 헤더 없이도 필터 체인을 통과한다")
    void doFilter_BypassesNonProtectedUris() throws Exception {
        MockHttpServletRequest warmupRequest = new MockHttpServletRequest("GET", "/api/internal/warmup/dummy-token");
        MockHttpServletResponse warmupResponse = new MockHttpServletResponse();

        filter.doFilter(warmupRequest, warmupResponse, filterChain);
        verify(filterChain).doFilter(warmupRequest, warmupResponse);

        MockHttpServletRequest healthRequest = new MockHttpServletRequest("GET", "/actuator/health");
        MockHttpServletResponse healthResponse = new MockHttpServletResponse();

        filter.doFilter(healthRequest, healthResponse, filterChain);
        verify(filterChain).doFilter(healthRequest, healthResponse);
    }
}
