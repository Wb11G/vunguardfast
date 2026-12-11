import { NextRequest, NextResponse } from "next/server";

export async function POST(request: NextRequest) {
  const backend = process.env.BACKEND_INTERNAL_URL ?? "http://127.0.0.1:8080";
  const response = await fetch(`${backend}/api/v1/auth/login`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: await request.text(),
    cache: "no-store",
  });
  const body = await response.json().catch(() => ({ message: "Backend tidak dapat dihubungi" }));
  if (!response.ok) return NextResponse.json(body, { status: response.status });

  const result = NextResponse.json({ user: body.user, expiresAt: body.expiresAt });
  const forwardedProto = request.headers.get("x-forwarded-proto");
  result.cookies.set("vendguard_session", body.token, {
    httpOnly: true,
    sameSite: "strict",
    secure: forwardedProto === "https",
    path: "/",
    expires: new Date(body.expiresAt),
  });
  return result;
}

