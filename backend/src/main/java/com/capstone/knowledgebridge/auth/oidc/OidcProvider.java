package com.capstone.knowledgebridge.auth.oidc;

import java.net.URI;
import java.util.Set;
import java.util.function.Predicate;

import org.springframework.security.oauth2.jwt.Jwt;

/**
 * One OpenID Connect provider. Endpoints are fixed per provider rather than discovered, so startup never needs the
 * network.
 *
 * @param subjectClaim
 *            the ID token claim that permanently identifies the person at this provider
 * @param issuerAccepted
 *            whether an ID token's issuer is one this provider may issue
 */
public record OidcProvider(String id, String displayName, String clientId, String clientSecret, URI authorizationUri,
		URI tokenUri, URI jwkSetUri, String scope, String subjectClaim, Predicate<Jwt> issuerAccepted) {

	static final String MICROSOFT = "microsoft";

	private static final String MICROSOFT_LOGIN = "https://login.microsoftonline.com/";

	private static final Set<String> MICROSOFT_MULTITENANT = Set.of("common", "organizations", "consumers");

	/**
	 * Microsoft signs each ID token with the user's own directory in the issuer ({@code tid}), so the issuer is checked
	 * against that template. A tenant-specific registration additionally requires the user's directory to match.
	 * {@code oid} is Microsoft's stable user id across apps; {@code sub} differs per app.
	 */
	static OidcProvider microsoft(OidcProperties.Microsoft settings) {
		String tenant = settings.tenant();
		String base = MICROSOFT_LOGIN + tenant;
		Predicate<Jwt> issuer = jwt -> {
			String userTenant = jwt.getClaimAsString("tid");
			return (MICROSOFT_LOGIN + userTenant + "/v2.0").equals(jwt.getClaimAsString("iss"))
					&& (MICROSOFT_MULTITENANT.contains(tenant) || tenant.equals(userTenant));
		};
		return new OidcProvider(MICROSOFT, "Microsoft", settings.clientId(), settings.clientSecret(),
				URI.create(base + "/oauth2/v2.0/authorize"), URI.create(base + "/oauth2/v2.0/token"),
				URI.create(base + "/discovery/v2.0/keys"), "openid profile email", "oid", issuer);
	}

	/** Never expose the client secret through logs or exception messages. */
	@Override
	public String toString() {
		return "OidcProvider[id=" + id + ", clientId=" + clientId + ", clientSecret=<redacted>]";
	}

}
