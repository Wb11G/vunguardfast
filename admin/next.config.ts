import type { NextConfig } from "next";

const nextConfig: NextConfig = {
  poweredByHeader: false,
  reactStrictMode: true,
  devIndicators: process.env.NEXT_PUBLIC_VENDGUARD_DESIGN_PILOT === "1" ? false : undefined,
};

export default nextConfig;

