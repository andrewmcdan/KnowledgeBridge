import { readApiError } from "../../api/apiError";

export type UserRole = "ADMIN" | "USER";

export interface AuthUser {
    id: number;
    email: string;
    displayName: string;
    role: UserRole;
}

export interface LoginResponse {
    token: string;
    expiresAt: string;
    user: AuthUser;
}

export async function register(displayName: string, email: string, password: string): Promise<LoginResponse> {
    const response = await fetch("/api/auth/register", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ displayName: displayName.trim(), email: email.trim(), password }),
    });
    if (!response.ok) throw await readApiError(response, "We could not create your account. Please try again.");
    const payload: unknown = await response.json();
    if (!isLoginResponse(payload) || payload.user.role !== "USER") throw new Error("The server returned an invalid registration response.");
    return payload;
}

function isAuthUser(value: unknown): value is AuthUser {
    if (typeof value !== "object" || value === null) return false;

    const user = value as Record<string, unknown>;
    return typeof user.id === "number" && typeof user.email === "string" && typeof user.displayName === "string" && (user.role === "ADMIN" || user.role === "USER");
}

function isLoginResponse(value: unknown): value is LoginResponse {
    if (typeof value !== "object" || value === null) return false;

    const response = value as Record<string, unknown>;
    return typeof response.token === "string" && response.token.length > 0 && typeof response.expiresAt === "string" && isAuthUser(response.user);
}

export async function login(email: string, password: string): Promise<LoginResponse> {
    const response = await fetch("/api/auth/login", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ email, password }),
    });

    if (response.status === 401) throw new Error("The email address or password is incorrect.");
    if (!response.ok) throw await readApiError(response, "We could not sign you in. Please try again.");

    const payload: unknown = await response.json();
    if (!isLoginResponse(payload)) throw new Error("The server returned an invalid sign-in response.");

    return payload;
}

export async function getCurrentUser(token: string): Promise<AuthUser> {
    const response = await fetch("/api/auth/me", {
        headers: { Authorization: `Bearer ${token}` },
    });

    if (!response.ok) throw await readApiError(response, "Your sign-in session is no longer valid.", `Bearer ${token}`);

    const payload: unknown = await response.json();
    if (!isAuthUser(payload)) throw new Error("The server returned an invalid user profile.");

    return payload;
}

export async function logout(token: string): Promise<void> {
    const response = await fetch("/api/auth/logout", {
        method: "POST",
        headers: { Authorization: `Bearer ${token}` },
    });
    if (!response.ok) throw await readApiError(response, "The server could not acknowledge sign-out.");
}

export interface SignInProvider {
    id: string;
    displayName: string;
}

const SIGN_IN_ERRORS: Record<string, string> = {
    CANCELLED: "Sign-in was cancelled.",
    EXPIRED: "Your sign-in took too long or was already used. Please try again.",
    EMAIL_MISSING: "Your account did not share an email address, so we could not create an account.",
    EMAIL_IN_USE: "An account with this email already exists. Sign in with your password instead.",
};

export function signInErrorMessage(reason: string): string {
    return SIGN_IN_ERRORS[reason] ?? "We could not sign you in with that account. Please try again.";
}

/** Browser navigation target, not a fetch: the backend redirects to the provider and back. */
export function providerSignInUrl(providerId: string, origin: string): string {
    return `/api/auth/oidc/${encodeURIComponent(providerId)}/start?${new URLSearchParams({ origin })}`;
}

export async function getSignInProviders(): Promise<SignInProvider[]> {
    const response = await fetch("/api/auth/providers");
    if (!response.ok) return [];
    const payload: unknown = await response.json();
    return Array.isArray(payload) ? (payload as unknown[]).filter(isSignInProvider) : [];
}

function isSignInProvider(value: unknown): value is SignInProvider {
    if (typeof value !== "object" || value === null) return false;

    const provider = value as Record<string, unknown>;
    return typeof provider.id === "string" && typeof provider.displayName === "string";
}

export async function exchangeSignInCode(code: string): Promise<LoginResponse> {
    const response = await fetch("/api/auth/oidc/exchange", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ code }),
    });

    if (response.status === 401) throw new Error(signInErrorMessage("EXPIRED"));
    if (!response.ok) throw await readApiError(response, signInErrorMessage("FAILED"));

    const payload: unknown = await response.json();
    if (!isLoginResponse(payload)) throw new Error("The server returned an invalid sign-in response.");

    return payload;
}
