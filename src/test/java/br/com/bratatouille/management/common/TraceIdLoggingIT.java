package br.com.bratatouille.management.common;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Trace id correlation: the id returned in an error response body must be
 * printed, in brackets, on the log lines of the same request - otherwise a
 * user-reported error cannot be found in the backend log (the gap that made
 * the 2026-12-16 purchase defects depend on Infra reading the live log).
 * A malformed JSON body is the deterministic trigger: the global handler
 * logs a WARN line and the factory builds the error body.
 */
@SpringBootTest
@ActiveProfiles("test")
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class TraceIdLoggingIT {

    private static final Pattern TRACE_ID_IN_BODY = Pattern.compile("\"traceId\":\"([^\"]+)\"");

    @Autowired
    private MockMvc mockMvc;

    @Test
    void logLineCarriesTheTraceIdSentByTheClient(CapturedOutput output) throws Exception {
        mockMvc.perform(post("/api/auth/dashboard/login")
                        .header("X-Request-Id", "trace-test-123")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{invalid json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.traceId").value("trace-test-123"));

        assertTrue(
                output.getAll().contains("[trace-test-123]"),
                "expected a log line carrying [trace-test-123]"
        );
    }

    @Test
    void logLineCarriesTheGeneratedTraceIdReturnedInTheResponse(CapturedOutput output) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/dashboard/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{invalid json"))
                .andExpect(status().isBadRequest())
                .andReturn();

        Matcher matcher = TRACE_ID_IN_BODY.matcher(result.getResponse().getContentAsString());
        assertTrue(matcher.find(), "error body must carry a traceId");
        String traceId = matcher.group(1);

        assertTrue(
                output.getAll().contains("[" + traceId + "]"),
                "expected a log line carrying the response traceId [" + traceId + "]"
        );
    }
}
