package com.capstone.knowledgebridge.auth.oidc;

import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import org.springframework.util.StringUtils;

/** The providers with complete credentials. Add a provider by adding its factory call to {@link #from}. */
public record OidcProviders(List<OidcProvider> enabled) {

	static OidcProviders from(OidcProperties properties) {
		return new OidcProviders(Stream.of(OidcProvider.microsoft(properties.microsoft()))
				.filter(provider -> StringUtils.hasText(provider.clientId())
						&& StringUtils.hasText(provider.clientSecret()))
				.toList());
	}

	public Optional<OidcProvider> find(String id) {
		return enabled.stream().filter(provider -> provider.id().equals(id)).findFirst();
	}

}
