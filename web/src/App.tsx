import { type FormEvent, useCallback, useEffect, useState } from "react";
import { ApiError, login, type Mismatch, openMismatches, resolve } from "./api";

const KINDS: Record<string, string> = {
  MISSING_AT_BANK: "Not in the bank's file",
  MISSING_IN_LEDGER: "Not in our ledger",
  DIFFERENT: "Different amount or currency",
  REPEATED_AT_BANK: "Repeated in the bank's file",
  UNREADABLE: "Unreadable line",
};

const message = (e: unknown) => (e instanceof Error ? e.message : "Something went wrong");

export function App() {
  // Kept in memory only: a script injected into the page could read it from local storage.
  const [token, setToken] = useState<string>();
  return (
    <main>
      <h1>Bank mismatches</h1>
      {token ? <Mismatches token={token} onExpired={() => setToken(undefined)} /> : <Login onLogin={setToken} />}
    </main>
  );
}

function Login({ onLogin }: { onLogin: (token: string) => void }) {
  const [error, setError] = useState("");

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = new FormData(event.currentTarget);
    try {
      onLogin((await login(String(form.get("username")), String(form.get("password")))).token);
    } catch (e) {
      setError(message(e));
    }
  }

  return (
    <form onSubmit={submit}>
      <label>Username <input name="username" autoComplete="username" required /></label>
      <label>Password <input name="password" type="password" autoComplete="current-password" required /></label>
      <button>Sign in</button>
      {error && <p role="alert">{error}</p>}
    </form>
  );
}

function Mismatches({ token, onExpired }: { token: string; onExpired: () => void }) {
  const [items, setItems] = useState<Mismatch[]>();
  const [error, setError] = useState("");

  const load = useCallback(async () => {
    try {
      setItems(await openMismatches(token));
    } catch (e) {
      if (e instanceof ApiError && e.status === 401) onExpired();
      else setError(message(e));
    }
  }, [token]);

  useEffect(() => void load(), [load]);

  async function submit(event: FormEvent<HTMLFormElement>, id: number) {
    event.preventDefault();
    setError("");
    try {
      await resolve(token, id, String(new FormData(event.currentTarget).get("note")));
    } catch (e) {
      setError(message(e));
    }
    await load(); // also after a conflict: a colleague may have resolved it first
  }

  return (
    <>
      {error && <p role="alert">{error}</p>}
      {!items ? !error && <p>Loading…</p> : items.length === 0 ? <p>Nothing is open.</p> : (
        <table>
          <thead><tr><th>Day</th><th>Problem</th><th>Detail</th><th>Resolve</th></tr></thead>
          <tbody>
            {items.map((m) => (
              <tr key={m.id}>
                <td>{m.businessDate}</td>
                <td>{KINDS[m.kind] ?? m.kind}</td>
                <td className="detail">{m.detail}</td>
                <td>
                  <form onSubmit={(e) => submit(e, m.id)}>
                    <input name="note" aria-label={`Note for ${m.detail}`} maxLength={500} required />
                    <button>Resolve</button>
                  </form>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </>
  );
}
