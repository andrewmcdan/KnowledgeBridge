package com.capstone.knowledgebridge.auth.oidc;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/** Random values and hashes for the sign-in flow. */
final class OidcSecrets {

	private static final SecureRandom RANDOM = new SecureRandom();

	private static final Base64.Encoder BASE64_URL = Base64.getUrlEncoder().withoutPadding();

	private OidcSecrets() {
	}

	/** 256 random bits as 43 URL-safe characters; valid as a state, nonce, PKCE verifier, or handoff code. */
	static String random() {
		byte[] bytes = new byte[32];
		RANDOM.nextBytes(bytes);
		return BASE64_URL.encodeToString(bytes);
	}

	/** SHA-256 as 64 hex characters, the form stored in the database. */
	static String hash(String value) {
		return HexFormat.of().formatHex(digest("SHA-256", value));
	}

	/** The PKCE S256 challenge for a verifier. */
	static String challenge(String verifier) {
		return BASE64_URL.encodeToString(digest("SHA-256", verifier));
	}

	static byte[] digest(String algorithm, String value) {
		try {
			return MessageDigest.getInstance(algorithm).digest(value.getBytes(StandardCharsets.UTF_8));
		} catch (NoSuchAlgorithmException exception) {
			throw new IllegalStateException(algorithm + " is not available", exception);
		}
	}

}
