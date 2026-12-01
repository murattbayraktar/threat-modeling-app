package com.bank.tm.app.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;

/**
 * İnternete açık deneme ortamları için tek parolalı HTTP Basic koruması. TM_BASIC_AUTH_PASSWORD tanımlı değilse
 * devre dışıdır (yerel geliştirme). Kullanıcı bazlı yetki vermez; canlı kullanımda SSO gerekir.
 */
@Component
public class BasicAuthFilter extends OncePerRequestFilter {

    /** Platform sağlık kontrolü kimlik bilgisi gönderemez; bu uç veri döndürmez. */
    static final String HEALTH_PATH = "/healthz";

    private final byte[] expected;

    public BasicAuthFilter(@Value("${TM_BASIC_AUTH_USER:analist}") String user,
                           @Value("${TM_BASIC_AUTH_PASSWORD:}") String password) {
        this.expected = password.isBlank() ? null
                : ("Basic " + Base64.getEncoder().encodeToString((user + ":" + password).getBytes(StandardCharsets.UTF_8)))
                .getBytes(StandardCharsets.UTF_8);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (HEALTH_PATH.equals(request.getRequestURI())) {
            response.setStatus(HttpServletResponse.SC_OK);
            return;
        }
        if (expected != null && !authorized(request.getHeader("Authorization"))) {
            response.setHeader("WWW-Authenticate", "Basic realm=\"TM Asistan\", charset=\"UTF-8\"");
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED);
            return;
        }
        chain.doFilter(request, response);
    }

    private boolean authorized(String header) {
        return header != null && MessageDigest.isEqual(expected, header.getBytes(StandardCharsets.UTF_8));
    }
}
