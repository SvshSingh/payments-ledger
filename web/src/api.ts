export type Mismatch = { id: number; businessDate: string; kind: string; detail: string };

export class ApiError extends Error {
  constructor(readonly status: number, message: string) {
    super(message);
  }
}

async function call<T>(path: string, token?: string, body?: unknown): Promise<T> {
  const response = await fetch(path, {
    method: body === undefined ? "GET" : "POST",
    headers: {
      ...(token && { Authorization: `Bearer ${token}` }),
      ...(body !== undefined && { "Content-Type": "application/json" }),
    },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  if (!response.ok) {
    const problem = await response.json().catch(() => ({}));
    throw new ApiError(response.status, problem.detail ?? `The request failed (${response.status})`);
  }
  return response.status === 204 ? (undefined as T) : response.json();
}

export const login = (username: string, password: string) =>
  call<{ token: string }>("/api/login", undefined, { username, password });
export const openMismatches = (token: string) => call<Mismatch[]>("/api/mismatches", token);
export const resolve = (token: string, id: number, note: string) =>
  call<void>(`/api/mismatches/${id}/resolve`, token, { note });
