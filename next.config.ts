import type {NextConfig} from 'next';
import {PHASE_DEVELOPMENT_SERVER} from 'next/constants';

export default function createNextConfig(phase: string): NextConfig {
  return {
    distDir: phase === PHASE_DEVELOPMENT_SERVER ? '.next-dev' : '.next',
    reactStrictMode: true,
    eslint: {
      ignoreDuringBuilds: true,
    },
    typescript: {
      ignoreBuildErrors: false,
    },
    // Allow access to remote image placeholder.
    images: {
      unoptimized: true,
      remotePatterns: [
        {
          protocol: 'https',
          hostname: 'picsum.photos',
          port: '',
          pathname: '/**', // This allows any path under the hostname
        },
      ],
    },
    output: 'standalone',
    experimental: {
      webpackMemoryOptimizations: true,
    },
    outputFileTracingExcludes: {
      '*': [
        '.next-dev/**',
        '.aistudio/**',
        '.git/**',
        'node_modules/.cache/**',
        'node_modules/@swc/core-linux-x64-gnu/**',
        'node_modules/@swc/core-linux-x64-musl/**',
        'node_modules/@esbuild/**',
        'node_modules/typescript/**',
        'node_modules/eslint/**',
        'node_modules/eslint-config-next/**',
        'node_modules/firebase-tools/**',
        'node_modules/tailwindcss/**',
        'node_modules/@tailwindcss/**',
        'node_modules/autoprefixer/**',
        'node_modules/@img/**',
        'node_modules/sharp/**',
      ],
    },
    webpack: (config, {dev}) => {
      // HMR is disabled in AI Studio via DISABLE_HMR env var.
      // Do not modify—file watching is disabled to prevent flickering during agent edits.
      if (dev && process.env.DISABLE_HMR === 'true') {
        config.watchOptions = {
          ignored: /.*/,
        };
      }
      if (config.output) {
        config.output.chunkLoadTimeout = 300000;
      }
      return config;
    },
  };
}
