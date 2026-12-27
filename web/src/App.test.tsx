import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { App } from "./App";

const item = { id: 5, businessDate: "2026-12-27", kind: "UNREADABLE", detail: "line 7: #broken" };
const answer = (status: number, body?: unknown) =>
  new Response(body === undefined ? null : JSON.stringify(body), { status });
const server = vi.fn<(path: string, init: RequestInit) => Promise<Response>>();

beforeEach(() => {
  server.mockReset();
  vi.stubGlobal("fetch", server);
});

async function signIn() {
  render(<App />);
  await userEvent.type(screen.getByLabelText("Username"), "omar");
  await userEvent.type(screen.getByLabelText("Password"), "secret");
  await userEvent.click(screen.getByRole("button", { name: "Sign in" }));
}

test("resolves a mismatch with a note", async () => {
  server
    .mockResolvedValueOnce(answer(200, { token: "t" }))
    .mockResolvedValueOnce(answer(200, [item]))
    .mockResolvedValueOnce(answer(204))
    .mockResolvedValueOnce(answer(200, []));
  await signIn();
  expect(await screen.findByText("Unreadable line")).toBeInTheDocument();
  await userEvent.type(screen.getByLabelText("Note for line 7: #broken"), "Asked the bank");
  await userEvent.click(screen.getByRole("button", { name: "Resolve" }));

  expect(await screen.findByText("Nothing is open.")).toBeInTheDocument();
  const [path, init] = server.mock.calls[2];
  expect(path).toBe("/api/mismatches/5/resolve");
  expect(init.body).toBe('{"note":"Asked the bank"}');
  expect(init.headers).toMatchObject({ Authorization: "Bearer t" });
});

test("shows why signing in failed", async () => {
  server.mockResolvedValueOnce(answer(401, { detail: "Wrong username or password" }));
  await signIn();
  expect(await screen.findByRole("alert")).toHaveTextContent("Wrong username or password");
});

test("says so when a colleague was faster, and refreshes the list", async () => {
  server
    .mockResolvedValueOnce(answer(200, { token: "t" }))
    .mockResolvedValueOnce(answer(200, [item]))
    .mockResolvedValueOnce(answer(409, { detail: "This mismatch is not open" }))
    .mockResolvedValueOnce(answer(200, []));
  await signIn();
  await userEvent.type(await screen.findByLabelText("Note for line 7: #broken"), "x");
  await userEvent.click(screen.getByRole("button", { name: "Resolve" }));
  expect(await screen.findByRole("alert")).toHaveTextContent("not open");
  expect(await screen.findByText("Nothing is open.")).toBeInTheDocument();
});

test("asks to sign in again when the token has expired", async () => {
  server.mockResolvedValueOnce(answer(200, { token: "t" })).mockResolvedValueOnce(answer(401));
  await signIn();
  expect(await screen.findByLabelText("Username")).toBeInTheDocument();
});
