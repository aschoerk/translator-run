package com.example.translator.config;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The filter must log every request exactly once with its final status, and must stay out of the
 * way of static resources. Status classification (DEBUG / WARN / ERROR) is chosen from the
 * response, so the servlet in these tests sets it explicitly.
 */
class RequestLoggingFilterTest {

    private final RequestLoggingFilter filter = new RequestLoggingFilter();

    private Logger logger;
    private ListAppender<ILoggingEvent> appender;
    private Level previousLevel;

    @BeforeEach
    void captureLog() {
        logger = (Logger) LoggerFactory.getLogger("translator.request");
        // Successful requests are only logged at DEBUG, so lower the level for the test.
        previousLevel = logger.getLevel();
        logger.setLevel(Level.DEBUG);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void releaseLog() {
        logger.detachAppender(appender);
        logger.setLevel(previousLevel);
    }

    @Test
    @DisplayName("a successful request is passed through and logged at DEBUG with its query")
    void successIsPassedThrough() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/settings");
        request.setQueryString("lang=de");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = chainWithStatus(200);

        filter.doFilter(request, response, chain);

        assertThat(chain.getRequest()).isNotNull();
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(events()).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.DEBUG);
            assertThat(event.getFormattedMessage()).startsWith("GET /api/settings?lang=de -> 200 (");
        });
    }

    @Test
    @DisplayName("a blank query string is not echoed into the log")
    void blankQueryStringIsSkipped() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/settings");
        request.setQueryString("   ");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chainWithStatus(200));

        assertThat(events()).singleElement().satisfies(event -> assertThat(event.getFormattedMessage())
                .startsWith("GET /api/settings -> 200 ("));
    }

    @Test
    @DisplayName("a 4xx is passed through and logged at WARN")
    void clientErrorIsPassedThrough() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/translate");
        request.setQueryString("a=1");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = chainWithStatus(400);

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(400);
        assertThat(events()).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getFormattedMessage()).startsWith("POST /api/translate?a=1 -> 400 (");
        });
    }

    @Test
    @DisplayName("a 5xx is passed through and logged at ERROR")
    void serverErrorIsPassedThrough() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/translate");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = chainWithStatus(502);

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(502);
        assertThat(events()).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.ERROR);
            assertThat(event.getFormattedMessage()).startsWith("GET /api/translate -> 502 (");
        });
    }

    @Test
    @DisplayName("static resources are served but never logged")
    void staticResourcesAreNotLogged() throws Exception {
        for (String uri : new String[]{"/css/app.css", "/js/app.js", "/favicon.ico"}) {
            MockFilterChain chain = chainWithStatus(200);

            filter.doFilter(new MockHttpServletRequest("GET", uri), new MockHttpServletResponse(), chain);

            assertThat(chain.getRequest()).as("%s must still be served", uri).isNotNull();
            assertThat(events()).as("%s must not be logged", uri).isEmpty();
        }
    }

    private List<ILoggingEvent> events() {
        return List.copyOf(appender.list);
    }

    /** A chain whose servlet answers with the given status. */
    private static MockFilterChain chainWithStatus(int status) {
        return new MockFilterChain(new HttpServlet() {
            @Override
            protected void service(HttpServletRequest request, HttpServletResponse response) {
                response.setStatus(status);
            }
        });
    }
}
