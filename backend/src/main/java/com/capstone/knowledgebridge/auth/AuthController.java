package com.capstone.knowledgebridge.auth;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import com.capstone.knowledgebridge.common.ApiError;
import com.capstone.knowledgebridge.configuration.SecurityConfiguration;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

	private static final Logger log = LoggerFactory.getLogger(AuthController.class);

	public record LoginRequest(@NotBlank String email, @NotEmpty String password) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	public record RegistrationRequest(@NotBlank @Size(max = 255) String displayName,
			@NotBlank @Email @Size(max = 255) String email, @NotNull @Size(max = 72) String password) {
		public RegistrationRequest {
			if (displayName != null) {
				displayName = displayName.trim();
			}
			if (email != null) {
				email = email.trim().toLowerCase(Locale.ROOT);
			}
		}

		@Override
		public String toString() {
			return "RegistrationRequest[credentials=<redacted>]";
		}
	}

	public record LoginResponse(String token, Instant expiresAt, MeResponse user) {
	}

	public record MeResponse(long id, String email, String displayName, String role) {
	}

	/** Row from app_user; password hash is only ever compared, never returned. */
	private record AppUser(long id, String email, String passwordHash, String displayName, String role,
			boolean enabled) {
	}

	private final JdbcTemplate jdbcTemplate;

	private final PasswordEncoder passwordEncoder;

	private final JwtEncoder jwtEncoder;

	private final Duration tokenTtl;

	public AuthController(JdbcTemplate jdbcTemplate, PasswordEncoder passwordEncoder, JwtEncoder jwtEncoder,
			Duration jwtTokenTtl) {
		this.jdbcTemplate = jdbcTemplate;
		this.passwordEncoder = passwordEncoder;
		this.jwtEncoder = jwtEncoder;
		this.tokenTtl = jwtTokenTtl;
	}

	@PostMapping("/login")
	public ResponseEntity<LoginResponse> login(@Valid @RequestBody LoginRequest request) {
		List<AppUser> matches = jdbcTemplate.query(
				"SELECT id, email, password_hash, display_name, role, enabled FROM app_user WHERE lower(btrim(email)) = ?",
				(rs, rowNum) -> new AppUser(rs.getLong("id"), rs.getString("email"), rs.getString("password_hash"),
						rs.getString("display_name"), rs.getString("role"), rs.getBoolean("enabled")),
				request.email().trim().toLowerCase(Locale.ROOT));

		// One generic failure path: never reveal whether the email or the password was
		// wrong, or that the account signs in through a provider and has no password.
		AppUser user = matches.isEmpty() ? null : matches.get(0);
		if (user == null || !user.enabled() || user.passwordHash() == null
				|| !passwordEncoder.matches(request.password(), user.passwordHash())) {
			log.info("Rejected login for {}", request.email());
			return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
		}

		return ResponseEntity.ok(createSession(toMeResponse(user)));
	}

	@PostMapping("/register")
	public ResponseEntity<?> register(@Valid @RequestBody RegistrationRequest request) {
		String password = request.password();
		if (password.codePointCount(0, password.length()) < 8
				|| password.getBytes(StandardCharsets.UTF_8).length > 72) {
			return ResponseEntity.badRequest().body(new ApiError("VALIDATION_ERROR",
					"Password must contain at least eight characters and fit within 72 UTF-8 bytes."));
		}
		List<MeResponse> created = jdbcTemplate.query("""
				INSERT INTO app_user (email, password_hash, display_name, role, enabled)
				VALUES (?, ?, ?, 'USER', true)
				ON CONFLICT DO NOTHING
				RETURNING id, email, display_name, role
				""", (row, index) -> new MeResponse(row.getLong("id"), row.getString("email"),
				row.getString("display_name"), row.getString("role")),
				request.email(), passwordEncoder.encode(password), request.displayName());
		if (created.isEmpty()) {
			return ResponseEntity.status(HttpStatus.CONFLICT).body(new ApiError("EMAIL_ALREADY_REGISTERED",
					"An account with this email already exists. Sign in instead."));
		}
		return ResponseEntity.status(HttpStatus.CREATED).body(createSession(created.get(0)));
	}

	private LoginResponse createSession(MeResponse user) {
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

	/**
	 * JWTs are stateless, so there is nothing to invalidate server-side; the client discards the token. The route
	 * exists so the frontend has a single place to call if a server-side deny-list is added later.
	 */
	@PostMapping("/logout")
	public ResponseEntity<Void> logout(@AuthenticationPrincipal Jwt jwt) {
		log.info("Logout for user {}", jwt.getSubject());
		return ResponseEntity.noContent().build();
	}

	/**
	 * The token was already verified by the security filter; just read its claims.
	 */
	@GetMapping("/me")
	public MeResponse me(@AuthenticationPrincipal Jwt jwt) {
		return new MeResponse(Long.parseLong(jwt.getSubject()), jwt.getClaimAsString("email"),
				jwt.getClaimAsString("name"), jwt.getClaimAsString(SecurityConfiguration.ROLE_CLAIM));
	}

	private static MeResponse toMeResponse(AppUser user) {
		return new MeResponse(user.id(), user.email(), user.displayName(), user.role());
	}

}
