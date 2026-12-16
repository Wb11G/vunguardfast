import { cookies } from "next/headers";
import { NextRequest, NextResponse } from "next/server";

type Context = { params: Promise<{ path: string[] }> };
const allowed = {
  GET: /^api\/v1\/(?:me|users|stores|locations|audit|devices(?:\/[a-f0-9-]{36}(?:\/screen\/[a-f0-9-]{36}(?:\/(?:frame|stream|h264))?|\/scrcpy(?:\/[a-f0-9-]{36})?)?)?)$/,
  POST: /^api\/v1\/(?:users|stores|locations|enrollment-codes|devices\/[a-f0-9-]{36}\/(?:actions|recovery-code|location|(?:screen|scrcpy)(?:\/[a-f0-9-]{36}\/(?:stop|input))?))$/,
};

async function forward(request: NextRequest, context: Context) {
  const token = (await cookies()).get("vendguard_session")?.value;
  if (!token) return NextResponse.json({ message: "Sesi tidak tersedia" }, { status: 401 });
  const { path } = await context.params;
  const relativePath = path.join("/");
  const pattern = request.method === "GET" ? allowed.GET : allowed.POST;
  if (!pattern.test(relativePath)) {
    return NextResponse.json({ message: "Rute tidak tersedia" }, { status: 404 });
  }
  const backend = process.env.BACKEND_INTERNAL_URL ?? "http://127.0.0.1:8080";
  const query = request.nextUrl.search;
  const headers = new Headers({ Authorization: `Bearer ${token}` });
  const contentType = request.headers.get("content-type");
  if (contentType) headers.set("Content-Type", contentType);
  const hasBody = request.method !== "GET" && request.method !== "HEAD";
  const response = await fetch(`${backend}/${path.join("/")}${query}`, {
    method: request.method,
    headers,
    body: hasBody ? await request.arrayBuffer() : undefined,
    cache: "no-store",
    redirect: "manual",
    signal: request.signal,
  });
  return new NextResponse(response.status === 204 ? null : response.body, {
    status: response.status,
    headers: {
      "Content-Type": response.headers.get("content-type") ?? "application/json",
      "Cache-Control": "no-store",
      "X-Content-Type-Options": "nosniff",
      "X-Accel-Buffering": "no",
    },
  });
}

export const GET = forward;
export const POST = forward;

