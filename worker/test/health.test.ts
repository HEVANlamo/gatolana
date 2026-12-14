import { describe, expect, it } from 'vitest';
import app from '../src/index';

describe('Wave 0 worker scaffold', () => {
  it('GET /health returns ok=true and keyless default', async () => {
    const res = await app.request('/health');
    expect(res.status).toBe(200);
    const json = (await res.json()) as {
      ok: boolean;
      service: string;
      clusterDefault: string;
      marketDataTier: string;
    };
    expect(json.ok).toBe(true);
    expect(json.service).toBe('gatolana-worker');
    expect(json.clusterDefault).toBe('devnet');
    expect(json.marketDataTier).toBe('keyless');
  });

  it('GET /.well-known/assetlinks.json returns app.gatolana.mobile entry', async () => {
    const res = await app.request('/.well-known/assetlinks.json');
    expect(res.status).toBe(200);
    const json = (await res.json()) as Array<{
      target: { namespace: string; package_name: string };
    }>;
    expect(Array.isArray(json)).toBe(true);
    expect(json[0]?.target?.namespace).toBe('android_app');
    expect(json[0]?.target?.package_name).toBe('app.gatolana.mobile');
  });
});
