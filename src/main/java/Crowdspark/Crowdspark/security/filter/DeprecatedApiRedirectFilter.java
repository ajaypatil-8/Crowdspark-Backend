// src/main/java/Crowdspark/Crowdspark/security/filter/DeprecatedApiRedirectFilter.java
// Feature #26 — API Versioning — Backward-Compatibility Filter
//
// Old clients (and the campaign media uploader) still call /api/* and /admin/*.
// These are forwarded internally to /api/v1/*, so security, CORS and rate limits
// apply to the real route. A 308 redirect does not work here: browsers reject a
// redirected CORS preflight, so every cross-origin upload failed.
//
// Set app.api.deprecation.sunset-date to announce a removal date.

package Crowdspark.Crowdspark.security.filter;

import jakarta.servlet.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 2)   // before Spring Security, which only knows /api/v1
public class DeprecatedApiRedirectFilter implements Filter {

    @Value("${app.api.deprecation.sunset-date:}")
    private String sunsetDate;

    @Value("${server.servlet.context-path:}")
    private String contextPath;

    @Override
    public void doFilter(ServletRequest req, ServletResponse res, FilterChain chain)
            throws IOException, ServletException {

        HttpServletRequest  request  = (HttpServletRequest) req;
        HttpServletResponse response = (HttpServletResponse) res;

        String uri  = request.getRequestURI();
        String path = (contextPath != null && !contextPath.isBlank() && uri.startsWith(contextPath))
                ? uri.substring(contextPath.length()) : uri;

        String redirectTarget = null;

        // /api/xxx  (but NOT /api/v1/xxx and NOT /api-docs)
        if (path.startsWith("/api/") && !path.startsWith("/api/v1/") && !path.startsWith("/api-docs")) {
            redirectTarget = "/api/v1" + path.substring("/api".length());
        }
        // /admin/xxx  →  /api/v1/admin/xxx
        else if (path.equals("/admin") || path.startsWith("/admin/")) {
            String suffix = path.startsWith("/admin/") ? path.substring("/admin".length()) : "";
            redirectTarget = "/api/v1/admin" + suffix;
        }

        if (redirectTarget != null) {
            String successor = contextPath + redirectTarget;
            log.debug("Deprecated path {} -> {}", uri, successor);

            String sunset = (sunsetDate != null && !sunsetDate.isBlank()) ? sunsetDate
                    : LocalDate.now().plusDays(90).format(DateTimeFormatter.ISO_LOCAL_DATE);

            response.setHeader("Deprecation", "true");
            response.setHeader("Sunset",      sunset);
            response.setHeader("Link",        "<" + successor + ">; rel=\"successor-version\"");
            response.setHeader("Warning",     "299 - \"Deprecated path. Use " + successor + "\"");
            // The original query string and body are preserved by the forward.
            request.getRequestDispatcher(redirectTarget).forward(request, response);
            return;
        }

        chain.doFilter(request, response);
    }
}
