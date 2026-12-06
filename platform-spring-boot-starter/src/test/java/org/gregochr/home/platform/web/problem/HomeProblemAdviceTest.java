package org.gregochr.home.platform.web.problem;

import static org.assertj.core.api.Assertions.assertThat;

import org.gregochr.home.platform.core.codec.EventCodec;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.async.AsyncRequestTimeoutException;

/** The advice's handling of a body that was cut off by the limit while Jackson read it. */
@Tag("spring")
class HomeProblemAdviceTest {

    private final HomeProblemAdvice advice = new HomeProblemAdvice();
    private final MockHttpServletRequest servletRequest = new MockHttpServletRequest();

    private ResponseEntity<Object> notReadable(Throwable cause) {
        HttpMessageNotReadableException failure = new HttpMessageNotReadableException("unreadable", cause,
            new ServletServerHttpRequest(servletRequest));
        return advice.handleHttpMessageNotReadable(failure, new HttpHeaders(), HttpStatus.BAD_REQUEST,
            new ServletWebRequest(servletRequest));
    }

    @Test
    void anOverflowBuriedInTheCauseChainIs413() {
        ResponseEntity<Object> response = notReadable(new IllegalStateException("wrapper",
            new RuntimeException("deeper", new BodyLimitExceededException(16384))));
        assertThat(response.getStatusCode().value()).isEqualTo(413);
        assertThat(((EventCodec.ProblemWire) response.getBody()).type())
            .isEqualTo("urn:home-control:problem:payload-too-large");
    }

    @Test
    void anUnreadableBodyWithoutAnOverflowIsInvalidRequest() {
        ResponseEntity<Object> response = notReadable(new IllegalStateException("not json"));
        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(((EventCodec.ProblemWire) response.getBody()).type())
            .isEqualTo("urn:home-control:problem:invalid-request");
    }

    @Test
    void aBodyWithNoCauseAtAllIsInvalidRequest() {
        assertThat(notReadable(null).getStatusCode().value()).isEqualTo(400);
    }

    @Test
    void anOverflowReportedByTheContainerIs413WhereverItIsInTheChain() {
        ResponseEntity<Object> response = advice.unexpected(new IllegalStateException("wrapper",
            new org.apache.tomcat.util.http.InvalidParameterException("too many bytes")));
        assertThat(response.getStatusCode().value()).isEqualTo(413);
        assertThat(((EventCodec.ProblemWire) response.getBody()).type())
            .isEqualTo("urn:home-control:problem:payload-too-large");
    }

    @Test
    void anAsyncTimeoutStaysA503WithARetryAfter() throws Exception {
        ResponseEntity<Object> response = advice.handleException(new AsyncRequestTimeoutException(),
            new ServletWebRequest(servletRequest));
        assertThat(response.getStatusCode().value()).isEqualTo(503);
        assertThat(((EventCodec.ProblemWire) response.getBody()).type())
            .isEqualTo("urn:home-control:problem:shutting-down");
        assertThat(response.getHeaders().getFirst("Retry-After")).isEqualTo("5");
    }

    @Test
    void anUnexpectedExceptionIs500WithoutItsMessage() {
        ResponseEntity<Object> response = advice.unexpected(new IllegalStateException("secret"));
        assertThat(response.getStatusCode().value()).isEqualTo(500);
        assertThat(((EventCodec.ProblemWire) response.getBody()).detail()).doesNotContain("secret");
    }
}
