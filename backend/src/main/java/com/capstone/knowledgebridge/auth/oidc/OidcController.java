package com.capstone.knowledgebridge.auth.oidc;

import java.net.URI;
import java.time.Duration;
import java.util.List;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.capstone.knowledgebridge.auth.AuthController.LoginResponse;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;

/**
 * Provider sign-in routes. {@code start} and {@code callback} are browser navigations, not API calls, so they answer
 * with redirects. All routes are public: the state, browser-binding cookie, and handoff code authorize them.
 */
@RestController
@RequestMapping("/api/auth")
public class OidcController {

	static final String BINDING_COOKIE = "kb_oidc_binding";

	private static final String COOKIE_PATH = "/api/auth/oidc";

	public record ProviderResponse(String id, String displayName) {
	}

	public record ExchangeRequest(@NotBlank String code) {
	}

	private final OidcProviders providers;

	private final OidcSignInService signIn;

	private final OidcProperties properties;

	public OidcController(OidcProviders providers, OidcSignInService signIn, OidcProperties properties) {
		this.providers = providers;
		this.signIn = signIn;
		this.properties = properties;
	}

	@GetMapping("/providers")
	public List<ProviderResponse> providers() {
		return providers.enabled().stream()
				.map(provider -> new ProviderResponse(provider.id(), provider.displayName())).toList();
	}

	@GetMapping("/oidc/{provider}/start")
	public ResponseEntity<Void> start(@PathVariable String provider, @RequestParam String origin) {
		OidcSignInService.Start start = signIn.start(provider, origin);
		return redirect(start.authorizationUrl(), bindingCookie(start.browserBinding(), properties.loginTtl(), origin));
	}

	@GetMapping("/oidc/{provider}/callback")
	public ResponseEntity<Void> callback(@PathVariable String provider, @RequestParam(required = false) String state,
			@RequestParam(required = false) String code, @RequestParam(required = false) String error,
			@CookieValue(name = BINDING_COOKIE, required = false) String binding) {
		String target = signIn.callback(provider, state, code, error, binding);
		return redirect(target, bindingCookie("", Duration.ZERO, target));
	}

	@PostMapping("/oidc/exchange")
	public ResponseEntity<LoginResponse> exchange(@Valid @RequestBody ExchangeRequest request) {
		return signIn.exchange(request.code()).map(ResponseEntity::ok)
				.orElseGet(() -> ResponseEntity.status(HttpStatus.UNAUTHORIZED).build());
	}

	/**
	 * SameSite=Lax still sends the cookie on the provider's top-level redirect back to the callback, but not on
	 * cross-site subrequests. Secure is set whenever the frontend is served over HTTPS.
	 */
	private static ResponseCookie bindingCookie(String value, Duration maxAge, String url) {
		return ResponseCookie.from(BINDING_COOKIE, value).httpOnly(true).secure(url.startsWith("https://"))
				.sameSite("Lax").path(COOKIE_PATH).maxAge(maxAge).build();
	}

	private static ResponseEntity<Void> redirect(String location, ResponseCookie cookie) {
		return ResponseEntity.status(HttpStatus.FOUND).location(URI.create(location))
				.header(HttpHeaders.SET_COOKIE, cookie.toString()).build();
	}

}
