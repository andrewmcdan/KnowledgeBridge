package com.capstone.knowledgebridge.auth.oidc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;

import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.util.UriComponentsBuilder;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import com.capstone.knowledgebridge.auth.oidc.OidcTokenVerifier.VerifiedIdentity;

import tools.jackson.databind.json.JsonMapper;

/**
 * The full sign-in flow through real routes, security, and Postgres. Only the two provider calls (code exchange and ID
 * token validation, covered by {@link OidcComponentsTests}) are replaced.
 */
@Testcontainers
@SpringBootTest(properties = {"knowledgebridge.gbrain.mode=in-memory", "knowledgebridge.gbrain.enabled=false",
		"knowledgebridge.oidc.microsoft.client-id=test-client", "knowledgebridge.oidc.microsoft.client-secret=secret",
		"knowledgebridge.oidc.frontend-origins=http://localhost:5173,https://kb.example.test"})
@AutoConfigureMockMvc
class OidcSignInFlowTests {

	@Container
	@ServiceConnection
	static final PostgreSQLContainer postgres = new PostgreSQLContainer(
			DockerImageName.parse("pgvector/pgvector:pg17").asCompatibleSubstituteFor("postgres"));

	private static final String ORIGIN = "http://localhost:5173";

	private static final String CALLBACK_PATH = "/api/auth/oidc/microsoft/callback";

	private static final String CALLBACK = ORIGIN + CALLBACK_PATH;

	private static final String ISSUER = "https://login.microsoftonline.com/tenant/v2.0";

	@Autowired
	private MockMvc mvc;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private JsonMapper json;

	@MockitoBean
	private OidcTokenClient tokenClient;

	@MockitoBean
	private OidcTokenVerifier verifier;

	private record Started(String state, String binding, String location, String cookie) {
	}

	@BeforeEach
	void cleanTables() {
		jdbc.update("DELETE FROM oidc_login_attempt");
		jdbc.update("DELETE FROM user_identity");
		jdbc.update("DELETE FROM app_user WHERE password_hash IS NULL");
		when(tokenClient.exchange(any(), eq("auth-code"), eq(CALLBACK), anyString())).thenReturn("id-token");
	}

	@Test
	void providersListsOnlyConfiguredProviders() throws Exception {
		mvc.perform(get("/api/auth/providers")).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
				.andExpect(jsonPath("$[0].id").value("microsoft"))
				.andExpect(jsonPath("$[0].displayName").value("Microsoft"));
	}

	@Test
	void startRedirectsToTheProviderWithPkceAndBindsTheBrowser() throws Exception {
		Started started = start(ORIGIN);

		Map<String, String> query = UriComponentsBuilder.fromUriString(started.location()).build().getQueryParams()
				.toSingleValueMap();
		assertThat(started.location()).startsWith("https://login.microsoftonline.com/common/oauth2/v2.0/authorize?");
		assertThat(query).containsEntry("client_id", "test-client").containsEntry("response_type", "code")
				.containsEntry("code_challenge_method", "S256").containsEntry("prompt", "select_account")
				.containsKeys("nonce", "code_challenge");
		assertThat(started.location()).contains("redirect_uri=http%3A%2F%2Flocalhost%3A5173%2Fapi%2Fauth%2Foidc"
				+ "%2Fmicrosoft%2Fcallback", "scope=openid+profile+email");
		assertThat(started.cookie()).contains("HttpOnly", "SameSite=Lax", "Path=/api/auth/oidc", "Max-Age=600")
				.doesNotContain("Secure");
		assertThat(start("https://kb.example.test").cookie()).contains("Secure");
		// Only hashes reach the database.
		assertThat(jdbc.queryForObject("SELECT count(*) FROM oidc_login_attempt WHERE state_hash = ?", Long.class,
				OidcSecrets.hash(started.state()))).isEqualTo(1);
	}

	@Test
	void startRejectsUnknownProvidersAndOrigins() throws Exception {
		mvc.perform(get("/api/auth/oidc/google/start").param("origin", ORIGIN)).andExpect(status().isNotFound());
		mvc.perform(get("/api/auth/oidc/microsoft/start").param("origin", "https://evil.example"))
				.andExpect(status().isBadRequest());
		assertRedirect(mvc.perform(get(CALLBACK_PATH).param("state", "unknown")).andReturn(),
				ORIGIN + "/?signin_error=EXPIRED");
		mvc.perform(get("/api/auth/oidc/google/callback").param("state", "x")).andExpect(status().isNotFound());
	}

	@Test
	void firstSignInCreatesAPasswordlessUserAndTheHandoffCodeWorksOnce() throws Exception {
		identity(new VerifiedIdentity(ISSUER, "object-1", " New.Person@Example.Test ", "  New Person  "));

		Started started = start(ORIGIN);
		MvcResult callback = callback(started, "auth-code");
		String location = callback.getResponse().getHeader(HttpHeaders.LOCATION);
		assertThat(location).startsWith(ORIGIN + "/?signin_code=");
		assertThat(callback.getResponse().getHeader(HttpHeaders.SET_COOKIE)).contains("Max-Age=0");

		Map<String, Object> user = jdbc.queryForMap(
				"SELECT id, email, password_hash, display_name, role FROM app_user WHERE email = 'new.person@example.test'");
		assertThat(user).containsEntry("password_hash", null).containsEntry("display_name", "New Person")
				.containsEntry("role", "USER");
		assertThat(jdbc.queryForObject(
				"SELECT count(*) FROM user_identity WHERE provider = 'microsoft' AND issuer = ? AND subject = 'object-1' AND last_login_at IS NOT NULL",
				Long.class, ISSUER)).isEqualTo(1);

		String handoff = handoffCode(location);
		String token = json.readTree(exchange(handoff).andExpect(status().isOk())
				.andExpect(jsonPath("$.user.email").value("new.person@example.test")).andReturn().getResponse()
				.getContentAsString()).get("token").asString();
		mvc.perform(get("/api/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
				.andExpect(status().isOk()).andExpect(jsonPath("$.id").value(user.get("id")))
				.andExpect(jsonPath("$.role").value("USER"));
		exchange(handoff).andExpect(status().isUnauthorized());

		// Signing in again finds the same account by identity, not by email.
		identity(new VerifiedIdentity(ISSUER, "object-1", "changed@example.test", "New Person"));
		String again = handoffCode(callback(start(ORIGIN), "auth-code").getResponse().getHeader(HttpHeaders.LOCATION));
		exchange(again).andExpect(status().isOk()).andExpect(jsonPath("$.user.id").value(user.get("id")));
	}

	@Test
	void callbacksMustComeFromTheStartingBrowserAndCanBeUsedOnce() throws Exception {
		identity(new VerifiedIdentity(ISSUER, "object-2", "once@example.test", "Once"));
		Started started = start(ORIGIN);

		assertRedirect(mvc.perform(get(CALLBACK_PATH).param("state", started.state()).param("code", "auth-code"))
				.andReturn(), ORIGIN + "/?signin_error=EXPIRED");
		assertRedirect(mvc.perform(get(CALLBACK_PATH).param("code", "auth-code")
				.cookie(new Cookie(OidcController.BINDING_COOKIE, started.binding()))).andReturn(),
				ORIGIN + "/?signin_error=EXPIRED");
		assertThat(callback(started, "auth-code").getResponse().getHeader(HttpHeaders.LOCATION))
				.startsWith(ORIGIN + "/?signin_code=");
		assertRedirect(callback(started, "auth-code"), ORIGIN + "/?signin_error=EXPIRED");
	}

	@Test
	void failuresRedirectWithAReasonAndDiscardTheAttempt() throws Exception {
		Started cancelled = start(ORIGIN);
		assertRedirect(mvc.perform(get(CALLBACK_PATH).param("state", cancelled.state())
				.param("error", "access_denied").cookie(new Cookie(OidcController.BINDING_COOKIE, cancelled.binding())))
				.andReturn(), ORIGIN + "/?signin_error=CANCELLED");

		identity(new VerifiedIdentity(ISSUER, "object-3", null, "No Email"));
		assertRedirect(callback(start(ORIGIN), "auth-code"), ORIGIN + "/?signin_error=EMAIL_MISSING");

		// The seeded password account owns this address; it must not be linked or replaced.
		identity(new VerifiedIdentity(ISSUER, "object-4", "ADMIN@acme.example", "Imposter"));
		assertRedirect(callback(start(ORIGIN), "auth-code"), ORIGIN + "/?signin_error=EMAIL_IN_USE");
		assertThat(jdbc.queryForObject("SELECT role FROM app_user WHERE email = 'admin@acme.example'", String.class))
				.isEqualTo("ADMIN");

		when(verifier.verify(any(), eq("id-token"), anyString())).thenThrow(new JwtException("bad signature"));
		assertRedirect(callback(start(ORIGIN), "auth-code"), ORIGIN + "/?signin_error=FAILED");

		assertThat(jdbc.queryForObject("SELECT count(*) FROM oidc_login_attempt", Long.class)).isZero();
		assertThat(jdbc.queryForObject("SELECT count(*) FROM user_identity", Long.class)).isZero();
	}

	@Test
	void namesFallBackToTheEmailAndAreTruncated() throws Exception {
		identity(new VerifiedIdentity(ISSUER, "object-5", "blank@example.test", "   "));
		callback(start(ORIGIN), "auth-code");
		identity(new VerifiedIdentity(ISSUER, "object-6", "long@example.test", "n".repeat(300)));
		callback(start(ORIGIN), "auth-code");

		assertThat(jdbc.queryForObject("SELECT display_name FROM app_user WHERE email = 'blank@example.test'",
				String.class)).isEqualTo("blank@example.test");
		assertThat(jdbc.queryForObject("SELECT display_name FROM app_user WHERE email = 'long@example.test'",
				String.class)).hasSize(255);
	}

	@Test
	void handoffCodesFailForDisabledUsersExpiryAndBlankInput() throws Exception {
		identity(new VerifiedIdentity(ISSUER, "object-7", "disabled@example.test", "Disabled"));
		String disabled = handoffCode(
				callback(start(ORIGIN), "auth-code").getResponse().getHeader(HttpHeaders.LOCATION));
		jdbc.update("UPDATE app_user SET enabled = false WHERE email = 'disabled@example.test'");
		exchange(disabled).andExpect(status().isUnauthorized());

		identity(new VerifiedIdentity(ISSUER, "object-8", "late@example.test", "Late"));
		String late = handoffCode(callback(start(ORIGIN), "auth-code").getResponse().getHeader(HttpHeaders.LOCATION));
		jdbc.update("UPDATE oidc_login_attempt SET expires_at = now() - interval '1 second'");
		exchange(late).andExpect(status().isUnauthorized());

		mvc.perform(post("/api/auth/oidc/exchange").contentType("application/json").content("{\"code\":\" \"}"))
				.andExpect(status().isBadRequest());
	}

	@Test
	void startingASignInRemovesExpiredAttempts() throws Exception {
		start(ORIGIN);
		jdbc.update("UPDATE oidc_login_attempt SET expires_at = now() - interval '1 second'");
		start(ORIGIN);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM oidc_login_attempt", Long.class)).isEqualTo(1);
	}

	private void identity(VerifiedIdentity identity) {
		when(verifier.verify(any(), eq("id-token"), anyString())).thenReturn(identity);
	}

	private Started start(String origin) throws Exception {
		MvcResult result = mvc.perform(get("/api/auth/oidc/microsoft/start").param("origin", origin))
				.andExpect(status().isFound()).andReturn();
		String location = result.getResponse().getHeader(HttpHeaders.LOCATION);
		String cookie = result.getResponse().getHeader(HttpHeaders.SET_COOKIE);
		String state = UriComponentsBuilder.fromUriString(location).build().getQueryParams().getFirst("state");
		String binding = cookie.substring(cookie.indexOf('=') + 1, cookie.indexOf(';'));
		return new Started(state, binding, location, cookie);
	}

	private MvcResult callback(Started started, String code) throws Exception {
		return mvc.perform(get(CALLBACK_PATH).param("state", started.state()).param("code", code)
				.cookie(new Cookie(OidcController.BINDING_COOKIE, started.binding()))).andExpect(status().isFound())
				.andReturn();
	}

	private ResultActions exchange(String code) throws Exception {
		return mvc.perform(post("/api/auth/oidc/exchange").contentType("application/json")
				.content(json.writeValueAsString(Map.of("code", code))));
	}

	private static String handoffCode(String location) {
		return UriComponentsBuilder.fromUriString(location).build().getQueryParams().getFirst("signin_code");
	}

	private static void assertRedirect(MvcResult result, String location) {
		assertThat(result.getResponse().getStatus()).isEqualTo(302);
		assertThat(result.getResponse().getHeader(HttpHeaders.LOCATION)).isEqualTo(location);
	}

}
