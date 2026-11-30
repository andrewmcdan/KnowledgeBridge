import { useEffect, useRef, useState, type FormEvent } from "react";
import { Link, useNavigate } from "react-router-dom";
import { AuthPageLayout } from "./AuthPageLayout";
import { getSignInProviders, providerSignInUrl, signInErrorMessage, type SignInProvider } from "./authApi";
import { useAuth } from "./useAuth";

export function LoginPage() {
    const navigate = useNavigate();
    const { signIn, signInWithCode, sessionExpired } = useAuth();
    // A provider sign-in returns here with ?signin_code= (exchanged for a session) or ?signin_error=.
    const [signInRedirect] = useState(() => new URLSearchParams(window.location.search));
    const signInCode = signInRedirect.get("signin_code");
    const signInReason = signInRedirect.get("signin_error");
    const exchangeStarted = useRef(false);
    const [providers, setProviders] = useState<SignInProvider[]>([]);
    const [email, setEmail] = useState("");
    const [password, setPassword] = useState("");
    const [showPassword, setShowPassword] = useState(false);
    const [remember, setRemember] = useState(false);
    const [error, setError] = useState<string | null>(signInReason ? signInErrorMessage(signInReason) : null);
    const [submitting, setSubmitting] = useState(Boolean(signInCode));

    useEffect(() => {
        let active = true;
        getSignInProviders()
            .then((available) => {
                if (active) setProviders(available);
            })
            .catch(() => undefined);
        return () => {
            active = false;
        };
    }, []);

    useEffect(() => {
        // Remove the one-time code from the address bar and history before using it.
        if (signInCode || signInReason) window.history.replaceState(null, "", window.location.pathname);
        if (!signInCode || exchangeStarted.current) return;
        exchangeStarted.current = true;
        signInWithCode(signInCode)
            .then(() => navigate("/ask-ai", { replace: true }))
            .catch((signInError: unknown) => {
                setError(signInError instanceof Error ? signInError.message : signInErrorMessage("FAILED"));
                setSubmitting(false);
            });
    }, [navigate, signInCode, signInReason, signInWithCode]);

    const submit = async (event: FormEvent<HTMLFormElement>) => {
        event.preventDefault();
        setError(null);
        setSubmitting(true);

        try {
            await signIn(email, password, remember);
            navigate("/ask-ai", { replace: true });
        } catch (signInError) {
            setError(signInError instanceof Error ? signInError.message : "We could not sign you in. Please try again.");
        } finally {
            setSubmitting(false);
        }
    };

    return (
        <AuthPageLayout labelledBy="sign-in-heading">
            <form className="login-form" onSubmit={submit}>
                <div className="login-form-heading">
                    <p className="login-eyebrow">WELCOME BACK</p>
                    <h1 id="sign-in-heading">Sign in to KnowledgeBridge</h1>
                    <p>Enter your details to access your workspace.</p>
                </div>

                {sessionExpired && <p role="status">Your session expired. Sign in again to continue.</p>}

                <label htmlFor="email">Email address</label>
                <input id="email" name="email" type="email" autoComplete="email" placeholder="you@company.com" value={email} onChange={(event) => setEmail(event.target.value)} required />

                <div className="login-password-label">
                    <label htmlFor="password">Password</label>
                    <button type="button">Forgot password?</button>
                </div>
                <div className="login-password-input">
                    <input
                        id="password"
                        name="password"
                        type={showPassword ? "text" : "password"}
                        autoComplete="current-password"
                        placeholder="Enter your password"
                        value={password}
                        onChange={(event) => setPassword(event.target.value)}
                        required
                    />
                    <button type="button" onClick={() => setShowPassword((visible) => !visible)} aria-label={showPassword ? "Hide password" : "Show password"}>
                        {showPassword ? "Hide" : "Show"}
                    </button>
                </div>

                <label className="login-remember">
                    <input type="checkbox" name="remember" checked={remember} onChange={(event) => setRemember(event.target.checked)} />
                    <span>Remember me on this device</span>
                </label>

                {error && (
                    <p className="login-error" role="alert">
                        {error}
                    </p>
                )}

                <button className="login-submit" type="submit" disabled={submitting}>
                    {submitting ? "Signing in…" : "Sign in"}
                </button>

                {providers.map((provider) => (
                    <a key={provider.id} className="login-provider" href={providerSignInUrl(provider.id, window.location.origin)}>
                        Sign in with {provider.displayName}
                    </a>
                ))}

                <Link className="login-create-account" to="/register">
                    Create account
                </Link>

                <p className="login-note">Use your KnowledgeBridge account to access the workspace.</p>
            </form>
        </AuthPageLayout>
    );
}
