package br.com.bratatouille.management.common.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;

/**
 * Resolves the request trace id once, at the very start of the chain, and
 * publishes it in two places for the whole request:
 *
 * - the MDC, under "traceId" - the log pattern prints it on every line, so
 *   any log line of a request can be correlated with the traceId the API
 *   returns in an error response (before this filter the id only existed
 *   inside the error body and appeared in no log line);
 * - a request attribute - ApiErrorResponseFactory reads it from there, so
 *   the id in the response body is guaranteed to be the same one in the
 *   logs, instead of a second id generated at error time.
 *
 * Resolution follows the precedence the error factory has always used:
 * X-Request-Id header, then X-Correlation-Id, then a generated UUID.
 * Ordered first so the security chain's own logging (401/403 handling
 * included) also carries the id.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TraceIdFilter extends OncePerRequestFilter {

    public static final String MDC_TRACE_ID_KEY = "traceId";
    public static final String TRACE_ID_ATTRIBUTE = TraceIdFilter.class.getName() + ".traceId";

    public static String resolveTraceId(HttpServletRequest request) {
        String requestId = request.getHeader("X-Request-Id");
        if (StringUtils.hasText(requestId)) {
            return requestId;
        }

        String correlationId = request.getHeader("X-Correlation-Id");
        if (StringUtils.hasText(correlationId)) {
            return correlationId;
        }

        return UUID.randomUUID().toString().replace("-", "");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String traceId = resolveTraceId(request);
        request.setAttribute(TRACE_ID_ATTRIBUTE, traceId);
        MDC.put(MDC_TRACE_ID_KEY, traceId);
        try {
            filterChain.doFilter(request, response);
        } finally {
            MDC.remove(MDC_TRACE_ID_KEY);
        }
    }
}
