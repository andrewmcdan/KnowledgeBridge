package com.capstone.knowledgebridge.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

@Testcontainers
class OidcSignInMigrationTests {

	@Container
	static final PostgreSQLContainer postgres = new PostgreSQLContainer(
			DockerImageName.parse("pgvector/pgvector:pg17").asCompatibleSubstituteFor("postgres"));

	private static final String STATE = "a".repeat(64);

	private JdbcTemplate jdbc;

	@BeforeEach
	void migratedDatabase() {
		Flyway flyway = Flyway.configure()
				.dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
				.cleanDisabled(false).load();
		flyway.clean();
		flyway.migrate();
		jdbc = new JdbcTemplate(
				new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
	}

	@Test
	void identitiesAreUniquePerProviderAccountAndPerUserAndFollowUserDeletion() {
		long first = user("first@example.test");
		long second = user("second@example.test");
		identity(first, "subject-1");

		assertThatThrownBy(() -> identity(second, "subject-1")).hasMessageContaining("uq_user_identity_subject");
		assertThatThrownBy(() -> identity(first, "subject-2")).hasMessageContaining("uq_user_identity_user_provider");

		jdbc.update("DELETE FROM app_user WHERE id = ?", first);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM user_identity", Long.class)).isZero();
	}

	@Test
	void handoffCodeAndUserMustBeSetTogether() {
		long userId = user("handoff@example.test");
		jdbc.update(
				"""
						INSERT INTO oidc_login_attempt (state_hash, browser_binding_hash, provider, code_verifier, nonce, frontend_origin, expires_at)
						VALUES (?, ?, 'microsoft', 'verifier', 'nonce', 'http://localhost:5173', now() + interval '10 minutes')
						""",
				STATE, STATE);

		assertThatThrownBy(() -> jdbc.update("UPDATE oidc_login_attempt SET user_id = ?", userId))
				.hasMessageContaining("ck_oidc_login_attempt_handoff");
		assertThatThrownBy(() -> jdbc.update("UPDATE oidc_login_attempt SET handoff_code_hash = ?", "b".repeat(64)))
				.hasMessageContaining("ck_oidc_login_attempt_handoff");

		jdbc.update("UPDATE oidc_login_attempt SET handoff_code_hash = ?, user_id = ?", "b".repeat(64), userId);
		assertThat(jdbc.queryForObject("SELECT user_id FROM oidc_login_attempt", Long.class)).isEqualTo(userId);
	}

	private long user(String email) {
		return jdbc.queryForObject(
				"INSERT INTO app_user (email, password_hash, display_name, role) VALUES (?, NULL, 'Provider User', 'USER') RETURNING id",
				Long.class, email);
	}

	private void identity(long userId, String subject) {
		jdbc.update(
				"INSERT INTO user_identity (user_id, provider, issuer, subject) VALUES (?, 'microsoft', 'https://login.microsoftonline.com/tenant/v2.0', ?)",
				userId, subject);
	}
}
