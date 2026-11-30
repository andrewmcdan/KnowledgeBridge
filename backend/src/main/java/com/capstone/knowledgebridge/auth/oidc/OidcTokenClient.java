package com.capstone.knowledgebridge.auth.oidc;

import java.util.Optional;

import org.springframework.http.MediaType;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import com.fasterxml.jackson.annotation.JsonProperty;

/** Exchanges an authorization code at the provider's token endpoint, server to server. */
public class OidcTokenClient {

	record TokenResponse(@JsonProperty("id_token") String idToken) {
	}

	private final RestClient restClient;

	OidcTokenClient(RestClient.Builder builder) {
		this.restClient = builder.build();
	}

	/**
	 * Only the ID token is kept: sign-in needs to know who the user is, not to call the provider later.
	 *
	 * @throws RestClientException
	 *             when the provider rejects the code or returns no ID token
	 */
	public String exchange(OidcProvider provider, String code, String redirectUri, String codeVerifier) {
		MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
		form.add("grant_type", "authorization_code");
		form.add("code", code);
		form.add("redirect_uri", redirectUri);
		form.add("code_verifier", codeVerifier);
		form.add("client_id", provider.clientId());
		form.add("client_secret", provider.clientSecret());
		form.add("scope", provider.scope());
		TokenResponse response = restClient.post().uri(provider.tokenUri())
				.contentType(MediaType.APPLICATION_FORM_URLENCODED).accept(MediaType.APPLICATION_JSON).body(form)
				.retrieve().body(TokenResponse.class);
		return Optional.ofNullable(response).map(TokenResponse::idToken)
				.orElseThrow(() -> new RestClientException("Token response contained no ID token"));
	}

}
