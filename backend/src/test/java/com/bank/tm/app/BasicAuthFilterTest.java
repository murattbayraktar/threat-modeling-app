package com.bank.tm.app;

import com.bank.tm.app.web.BasicAuthFilter;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BasicAuthFilterTest {

    private static int status(BasicAuthFilter filter, String path, String credentials) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
        if (credentials != null) {
            request.addHeader("Authorization",
                    "Basic " + Base64.getEncoder().encodeToString(credentials.getBytes(StandardCharsets.UTF_8)));
        }
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response.getStatus();
    }

    @Test
    void requiresPasswordWhenConfigured() throws Exception {
        BasicAuthFilter filter = new BasicAuthFilter("analist", "gizli");
        assertEquals(401, status(filter, "/api/meta", null));
        assertEquals(401, status(filter, "/api/meta", "analist:yanlis"));
        assertEquals(200, status(filter, "/api/meta", "analist:gizli"));
        assertEquals(200, status(filter, "/healthz", null));
    }

    @Test
    void openWhenPasswordIsBlank() throws Exception {
        assertEquals(200, status(new BasicAuthFilter("analist", ""), "/api/meta", null));
    }
}
