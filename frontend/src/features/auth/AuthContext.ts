import { createContext } from "react";
import type { AuthUser } from "./authApi";

export type AuthStatus = "loading" | "unauthenticated" | "authenticated";

export interface AuthContextValue {
    status: AuthStatus;
    user: AuthUser | null;
    sessionExpired: boolean;
    signIn: (email: string, password: string, remember: boolean) => Promise<void>;
    signUp: (displayName: string, email: string, password: string) => Promise<void>;
    signInWithCode: (code: string) => Promise<void>;
    signOut: () => Promise<void>;
}

export const authContext = createContext<AuthContextValue | null>(null);
