package com.nhom6.motofix.service;

public interface GoogleIdTokenVerifier {

    record VerifiedGoogleClaims(
            String sub,
            String email,
            boolean emailVerified,
            String fullName,
            String avatarUrl
    ) {
    }

    VerifiedGoogleClaims verify(String idToken);
}
