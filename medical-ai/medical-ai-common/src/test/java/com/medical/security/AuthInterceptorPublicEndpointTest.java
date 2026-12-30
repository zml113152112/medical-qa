package com.medical.security;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuthInterceptorPublicEndpointTest {

    @Test
    void onlyExplicitMiniEndpointsAreAnonymous() {
        assertTrue(AuthInterceptor.isPublicEndpoint("/api/v1/mini/auth/login", "POST"));
        assertTrue(AuthInterceptor.isPublicEndpoint("/api/v1/mini/auth/config", "GET"));
        assertTrue(AuthInterceptor.isPublicEndpoint("/api/v1/mini/user/avatar/12_34.png", "GET"));
        assertFalse(AuthInterceptor.isPublicEndpoint("/api/v1/mini/user/me", "GET"));
        assertFalse(AuthInterceptor.isPublicEndpoint("/api/v1/mini/user/avatar/12_34.png/extra", "GET"));
        assertFalse(AuthInterceptor.isPublicEndpoint("/api/v1/mini/auth/login", "GET"));
    }

    @Test
    void knowledgePublicPrefixIsReadOnly() {
        assertTrue(AuthInterceptor.isPublicEndpoint("/api/v1/knowledge/public/search", "GET"));
        assertFalse(AuthInterceptor.isPublicEndpoint("/api/v1/knowledge/public/search", "POST"));
    }
}
