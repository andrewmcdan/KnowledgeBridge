package com.capstone.knowledgebridge.auth;

import java.time.Duration;
import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Component;

import com.capstone.knowledgebridge.auth.AuthController.LoginResponse;
import com.capstone.knowledgebridge.auth.AuthController.MeResponse;
import com.capstone.knowledgebridge.configuration.SecurityConfiguration;

/** Issues the backend session JWT. Password login, registration, and provider sign-in all end here. */
@Component
public class SessionIssuer {

	private static final Logger log = LoggerFactory.getLogger(SessionIssuer.class);

	private final JwtEncoder jwtEncoder;

	private final Duration tokenTtl;

	public SessionIssuer(JwtEncoder jwtEncoder, Duration jwtTokenTtl) {
		this.jwtEncoder = jwtEncoder;
		this.tokenTtl = jwtTokenTtl;
	}

	public LoginResponse issue(MeResponse user) {
		Instant now = Instant.now();
		Instant expiresAt = now.plus(tokenTtl);
		JwtClaimsSet claims = JwtClaimsSet.builder()
				.issuer("knowledgebridge")
				.subject(Long.toString(user.id()))
				.issuedAt(now)
				.expiresAt(expiresAt)
				.claim("email", user.email())
				.claim("name", user.displayName())
				.claim(SecurityConfiguration.ROLE_CLAIM, user.role())
				.build();
		JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
		String token = jwtEncoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();

		log.info("Issued token for user {} ({})", user.id(), user.role());
		return new LoginResponse(token, expiresAt, user);
	}

}
