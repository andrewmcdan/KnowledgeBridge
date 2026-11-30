package com.capstone.knowledgebridge.auth.oidc;

import java.util.Locale;
import java.util.Optional;
import java.util.function.Predicate;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.capstone.knowledgebridge.auth.AuthController.MeResponse;
import com.capstone.knowledgebridge.auth.oidc.OidcTokenVerifier.VerifiedIdentity;

/**
 * Finds or creates the KnowledgeBridge account for a provider identity. Identities are matched only by issuer and
 * subject. An email that already belongs to another account is refused rather than linked, because providers do not
 * guarantee the address is verified.
 */
@Service
public class OidcAccounts {

	private static final int MAX_DISPLAY_NAME = 255;

	private final JdbcTemplate jdbc;

	public OidcAccounts(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	/**
	 * @throws OidcSignInException
	 *             with EMAIL_MISSING or EMAIL_IN_USE when a new account cannot be created
	 */
	@Transactional
	public long findOrCreate(String provider, VerifiedIdentity identity) {
		Optional<Long> existing = jdbc.query("""
				UPDATE user_identity SET last_login_at = now()
				WHERE provider = ? AND issuer = ? AND subject = ?
				RETURNING user_id
				""", (row, index) -> row.getLong("user_id"), provider, identity.issuer(), identity.subject()).stream()
				.findFirst();
		if (existing.isPresent()) {
			return existing.get();
		}
		String email = Optional.ofNullable(identity.email()).map(value -> value.strip().toLowerCase(Locale.ROOT))
				.orElseThrow(() -> new OidcSignInException(OidcSignInException.Reason.EMAIL_MISSING));
		String name = Optional.ofNullable(identity.name()).map(String::strip).filter(Predicate.not(String::isEmpty))
				.orElse(email);
		long userId = jdbc.query("""
				INSERT INTO app_user (email, password_hash, display_name, role, enabled)
				VALUES (?, NULL, ?, 'USER', true)
				ON CONFLICT DO NOTHING
				RETURNING id
				""", (row, index) -> row.getLong("id"), email,
				name.substring(0, Math.min(name.length(), MAX_DISPLAY_NAME))).stream().findFirst()
				.orElseThrow(() -> new OidcSignInException(OidcSignInException.Reason.EMAIL_IN_USE));
		jdbc.update("""
				INSERT INTO user_identity (user_id, provider, issuer, subject, last_login_at)
				VALUES (?, ?, ?, ?, now())
				""", userId, provider, identity.issuer(), identity.subject());
		return userId;
	}

	/** The account for a session, or empty when it no longer exists or is disabled. */
	public Optional<MeResponse> enabledUser(long userId) {
		return jdbc.query("SELECT id, email, display_name, role FROM app_user WHERE id = ? AND enabled",
				(row, index) -> new MeResponse(row.getLong("id"), row.getString("email"),
						row.getString("display_name"), row.getString("role")),
				userId).stream().findFirst();
	}

}
