package com.capstone.knowledgebridge.auth.oidc;

/** A sign-in failure the user can act on. Its reason is sent to the frontend as {@code /?signin_error=<reason>}. */
public class OidcSignInException extends RuntimeException {

	public enum Reason {
		/** The user declined at the provider, or the provider returned an error. */
		CANCELLED,
		/** The sign-in was not started in this browser, took too long, or was already used. */
		EXPIRED,
		/** The provider sent no email address for a new account. */
		EMAIL_MISSING,
		/** Another account already uses the email address. */
		EMAIL_IN_USE,
		/** Anything else; details are logged, not shown. */
		FAILED
	}

	private final Reason reason;

	public OidcSignInException(Reason reason) {
		super(reason.name());
		this.reason = reason;
	}

	public Reason reason() {
		return reason;
	}

}
