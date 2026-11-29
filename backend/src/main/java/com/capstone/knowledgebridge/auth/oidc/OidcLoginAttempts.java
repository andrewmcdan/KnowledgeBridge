package com.capstone.knowledgebridge.auth.oidc;

import java.time.Duration;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Rows of {@code oidc_login_attempt}. Every lookup is a single atomic statement, so a state or handoff code can be used
 * at most once even when requests race.
 */
@Repository
public class OidcLoginAttempts {

	/** A started sign-in, as needed by the callback. */
	public record Attempt(long id, String codeVerifier, String nonce, String frontendOrigin) {
	}

	private final JdbcTemplate jdbc;

	public OidcLoginAttempts(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	public void create(String provider, String stateHash, String bindingHash, String codeVerifier, String nonce,
			String frontendOrigin, Duration ttl) {
		jdbc.update("DELETE FROM oidc_login_attempt WHERE expires_at < now()");
		jdbc.update("""
				INSERT INTO oidc_login_attempt
				    (state_hash, browser_binding_hash, provider, code_verifier, nonce, frontend_origin, expires_at)
				VALUES (?, ?, ?, ?, ?, ?, now() + make_interval(secs => ?))
				""", stateHash, bindingHash, provider, codeVerifier, nonce, frontendOrigin, ttl.toSeconds());
	}

	/**
	 * Claims a pending attempt for its callback. The row must match the state, the browser that started it, and the
	 * provider, and be unexpired. Claiming expires it immediately, so a replayed callback finds nothing.
	 */
	public Optional<Attempt> claim(String provider, String stateHash, String bindingHash) {
		return jdbc.query("""
				UPDATE oidc_login_attempt SET expires_at = now()
				WHERE state_hash = ? AND browser_binding_hash = ? AND provider = ?
				    AND handoff_code_hash IS NULL AND expires_at > now()
				RETURNING id, code_verifier, nonce, frontend_origin
				""",
				(row, index) -> new Attempt(row.getLong("id"), row.getString("code_verifier"), row.getString("nonce"),
						row.getString("frontend_origin")),
				stateHash,
				bindingHash, provider).stream().findFirst();
	}

	/** Records the signed-in user and the hash of the one-time code the frontend will exchange. */
	public void complete(long id, String handoffHash, long userId, Duration ttl) {
		jdbc.update("""
				UPDATE oidc_login_attempt
				SET handoff_code_hash = ?, user_id = ?, expires_at = now() + make_interval(secs => ?)
				WHERE id = ?
				""", handoffHash, userId, ttl.toSeconds(), id);
	}

	public void delete(long id) {
		jdbc.update("DELETE FROM oidc_login_attempt WHERE id = ?", id);
	}

	/** Consumes an unexpired handoff code and returns its user. */
	public Optional<Long> consumeHandoff(String handoffHash) {
		return jdbc.query("""
				DELETE FROM oidc_login_attempt
				WHERE handoff_code_hash = ? AND expires_at > now()
				RETURNING user_id
				""", (row, index) -> row.getLong("user_id"), handoffHash).stream().findFirst();
	}

}
