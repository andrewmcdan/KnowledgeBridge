package com.capstone.knowledgebridge.auth.oidc;

import java.net.http.HttpClient;
import java.time.Duration;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestTemplate;

import com.capstone.knowledgebridge.auth.SessionIssuer;

/** Wires provider sign-in. Nothing contacts a provider during startup. */
@Configuration
@EnableConfigurationProperties(OidcProperties.class)
public class OidcConfiguration {

	private static final Duration TIMEOUT = Duration.ofSeconds(10);

	@Bean
	OidcProviders oidcProviders(OidcProperties properties) {
		return OidcProviders.from(properties);
	}

	@Bean
	OidcTokenClient oidcTokenClient() {
		return new OidcTokenClient(RestClient.builder().requestFactory(requestFactory()));
	}

	@Bean
	OidcTokenVerifier oidcTokenVerifier() {
		return new OidcTokenVerifier(OidcConfiguration::remoteDecoder);
	}

	@Bean
	OidcSignInService oidcSignInService(OidcProperties properties, OidcProviders providers, OidcLoginAttempts attempts,
			OidcTokenClient tokenClient, OidcTokenVerifier verifier, OidcAccounts accounts, SessionIssuer sessions) {
		return new OidcSignInService(properties, providers, attempts, tokenClient, verifier, accounts, sessions);
	}

	/** Fetches and caches the provider's signing keys on first use. Only RS256, the algorithm providers sign with. */
	static NimbusJwtDecoder remoteDecoder(OidcProvider provider) {
		return NimbusJwtDecoder.withJwkSetUri(provider.jwkSetUri().toString())
				.jwsAlgorithm(SignatureAlgorithm.RS256).restOperations(new RestTemplate(requestFactory())).build();
	}

	private static JdkClientHttpRequestFactory requestFactory() {
		JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
				HttpClient.newBuilder().connectTimeout(TIMEOUT).build());
		factory.setReadTimeout(TIMEOUT);
		return factory;
	}

}
