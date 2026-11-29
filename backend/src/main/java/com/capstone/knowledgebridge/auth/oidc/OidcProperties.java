package com.capstone.knowledgebridge.auth.oidc;

import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Provider sign-in settings. A provider without a client id and secret is disabled, so the application runs without any
 * provider configured.
 *
 * @param frontendOrigins
 *            origins the backend may redirect back to after sign-in; each must also be registered with the provider as
 *            {@code <origin>/api/auth/oidc/<provider>/callback}
 * @param loginTtl
 *            how long a started sign-in may take
 * @param handoffTtl
 *            how long the frontend has to exchange the one-time handoff code for a session
 */
@ConfigurationProperties("knowledgebridge.oidc")
public record OidcProperties(List<String> frontendOrigins, Duration loginTtl, Duration handoffTtl,
		Microsoft microsoft) {

	/**
	 * Microsoft Entra ID app registration.
	 *
	 * @param tenant
	 *            {@code common}, {@code organizations}, or {@code consumers} for multitenant sign-in, or a tenant id to
	 *            accept only that directory
	 */
	public record Microsoft(String clientId, String clientSecret, String tenant) {

		/** Never expose the client secret through logs, actuator output, or exception messages. */
		@Override
		public String toString() {
			return "Microsoft[clientId=" + clientId + ", clientSecret=<redacted>, tenant=" + tenant + "]";
		}
	}

}
