/**
 * 목우촌 멍수무강 앱 설정 서버 (Cloudflare Worker)
 *
 * 공개:  GET /config       앱이 실행할 때 받아 가는 아이콘·스플래시 일정
 *        GET /img/<id>     스플래시 이미지
 *        GET /icons/<key>  아이콘 미리보기 (public/ 정적 파일)
 * 관리:  /admin/*          blog.moguchonforpet.co.kr/admin/app-logo/ 가 프록시한다.
 *                          블로그 관리자 로그인을 통과한 요청만 x-proxy-secret 을 달고 들어온다.
 */
import ADMIN_HTML from './admin.html';
import ICONS from '../../branding/icons.json';
import { IMG_ID, emptyState, validateState, publicConfig, referencedImages } from './logic.js';

const ICON_KEYS = new Set(ICONS.map((i) => i.key));
const IMG_TYPES = { 'image/png': 'png', 'image/jpeg': 'jpg', 'image/webp': 'webp' };
const MAX_IMG = 2 * 1024 * 1024;

const json = (body, status = 200, cache = 'no-store') =>
  new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json; charset=utf-8', 'Cache-Control': cache },
  });

/** 타이밍 공격을 피하려고 상수 시간에 비교한다 */
function safeEqual(a, b) {
  if (typeof a !== 'string' || typeof b !== 'string' || a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return diff === 0;
}

const getState = async (env, cacheTtl) => (await env.APP.get('state', { type: 'json', cacheTtl })) ?? emptyState();

/** 상태가 참조하는 이미지가 실제로 있는지. KV list 는 최대 60초 늦게 반영되므로 키를 직접 읽는다. */
async function existingImages(env, ids) {
  const found = new Set();
  await Promise.all(
    [...ids].map(async (id) => {
      if (!IMG_ID.test(id)) return;
      const body = await env.APP.get(`img:${id}`, 'stream');
      if (body) {
        found.add(id);
        await body.cancel();
      }
    }),
  );
  return found;
}

async function removeUnused(env, keep) {
  let cursor;
  do {
    const page = await env.APP.list({ prefix: 'img:', cursor });
    await Promise.all(
      page.keys.map((k) => k.name.slice(4)).filter((id) => !keep.has(id)).map((id) => env.APP.delete(`img:${id}`)),
    );
    cursor = page.list_complete ? null : page.cursor;
  } while (cursor);
}

async function admin(request, env, path, origin) {
  const secret = request.headers.get('x-proxy-secret') ?? '';
  if (!env.PROXY_SECRET || !safeEqual(secret, env.PROXY_SECRET)) return new Response('Forbidden', { status: 403 });
  // 다른 사이트의 폼 전송(CSRF)으로는 붙일 수 없는 헤더를 쓰기 요청에 요구한다
  if (request.method !== 'GET' && request.headers.get('x-admin-ui') !== '1') return json({ error: '잘못된 요청입니다' }, 400);

  if (path === '/admin' || path === '/admin/') {
    return new Response(ADMIN_HTML, {
      headers: { 'Content-Type': 'text/html; charset=utf-8', 'Cache-Control': 'no-store', 'X-Robots-Tag': 'noindex' },
    });
  }

  if (path === '/admin/api/state' && request.method === 'GET') {
    return json({
      state: await getState(env),
      icons: ICONS.map((i) => ({ ...i, preview: `${origin}/icons/${i.key}.png` })),
      imageBase: `${origin}/img/`,
      configUrl: `${origin}/config`,
    });
  }

  if (path === '/admin/api/state' && request.method === 'PUT') {
    const body = await request.json().catch(() => null);
    const current = await getState(env);
    if ((body?.baseUpdatedAt ?? null) !== current.updatedAt) {
      return json({ error: '다른 곳에서 먼저 저장했습니다. 새로고침한 뒤 다시 저장하세요.' }, 409);
    }
    const wanted = new Set(
      [body?.defaultSplash, ...(body?.schedules ?? []).map((s) => s?.splash), ...(body?.icons ?? []).map((ic) => ic?.img)].filter(
        (id) => typeof id === 'string',
      ),
    );
    let next;
    try {
      next = validateState(body, ICON_KEYS, await existingImages(env, wanted));
    } catch (e) {
      return json({ error: e.message }, 400);
    }
    await env.APP.put('state', JSON.stringify(next));
    await removeUnused(env, referencedImages(next));
    return json({ state: next });
  }

  if (path === '/admin/api/images' && request.method === 'POST') {
    const type = (request.headers.get('content-type') ?? '').split(';')[0].trim().toLowerCase();
    const ext = IMG_TYPES[type];
    if (!ext) return json({ error: 'PNG, JPG, WEBP 이미지만 올릴 수 있습니다' }, 400);
    const buf = await request.arrayBuffer();
    if (!buf.byteLength || buf.byteLength > MAX_IMG) return json({ error: '이미지는 2MB 이하여야 합니다' }, 400);
    const digest = new Uint8Array(await crypto.subtle.digest('SHA-256', buf));
    const id = `${[...digest].map((b) => b.toString(16).padStart(2, '0')).join('').slice(0, 32)}.${ext}`;
    await env.APP.put(`img:${id}`, buf, { metadata: { type } });
    return json({ id, url: `${origin}/img/${id}` });
  }

  return json({ error: 'Not found' }, 404);
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    const path = url.pathname;

    if (path === '/admin' || path.startsWith('/admin/')) return admin(request, env, path, url.origin);

    if (request.method !== 'GET' && request.method !== 'HEAD') return new Response('Method Not Allowed', { status: 405 });

    if (path === '/config') {
      return json(publicConfig(await getState(env, 60), url.origin), 200, 'public, max-age=300');
    }

    if (path.startsWith('/img/')) {
      const id = path.slice(5);
      if (!IMG_ID.test(id)) return new Response('Not found', { status: 404 });
      const { value, metadata } = await env.APP.getWithMetadata(`img:${id}`, { type: 'stream', cacheTtl: 3600 });
      if (!value) return new Response('Not found', { status: 404 });
      return new Response(value, {
        headers: {
          'Content-Type': metadata?.type ?? 'application/octet-stream',
          // id 가 내용 해시라 바뀌지 않는다
          'Cache-Control': 'public, max-age=31536000, immutable',
        },
      });
    }

    if (path === '/') return new Response('목우촌 멍수무강 앱 설정 서버', { headers: { 'Content-Type': 'text/plain; charset=utf-8' } });
    return new Response('Not found', { status: 404 });
  },
};
