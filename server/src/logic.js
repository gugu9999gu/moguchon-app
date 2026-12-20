// 앱 아이콘·스플래시 일정의 검증과 공개 설정 계산 (Worker와 테스트가 함께 쓰는 순수 로직)

export const IMG_ID = /^[a-f0-9]{32}\.(png|jpg|webp)$/;
const SCHEDULE_ID = /^[a-z0-9-]{1,40}$/;
const COLOR = /^#[0-9a-fA-F]{6}$/;
const MAX_SCHEDULES = 100;
const MAX_ICONS = 30;
/** 관리 화면에서 올린 아이콘 key. Android alias·iOS 아이콘 이름에 그대로 쓰인다 (tools/make_icons.py 의 KEY 와 같다) */
export const ICON_KEY = /^[a-z][a-z0-9]{1,19}$/;

export const emptyState = () => ({ schedules: [], icons: [], defaultSplash: null, defaultBg: '#FFFFFF', updatedAt: null });

function fail(msg) {
  throw new Error(msg);
}

function checkImage(id, imageIds, where) {
  if (id == null || id === '') return null;
  if (typeof id !== 'string' || !IMG_ID.test(id)) fail(`${where}: 이미지 값이 올바르지 않습니다`);
  if (!imageIds.has(id)) fail(`${where}: 업로드되지 않은 이미지입니다`);
  return id;
}

/**
 * 관리 화면에서 올린 아이콘 목록. 앱에 이미 들어간(appIconKeys 에 있는) key 는 빼서 원본 이미지가 정리되게 한다.
 * 홈 화면 아이콘은 앱 안에 있어야 바뀌므로, 올린 아이콘은 tools/make_icons.py --pull 로 다음 앱 빌드에 들어간다.
 */
function checkIcons(list, appIconKeys, imageIds) {
  if (list == null) return [];
  if (!Array.isArray(list)) fail('아이콘 목록 형식이 올바르지 않습니다');
  if (list.length > MAX_ICONS) fail(`올린 아이콘은 최대 ${MAX_ICONS}개까지 둘 수 있습니다`);
  const seen = new Set();
  return list
    .filter((ic) => !appIconKeys.has(ic?.key))
    .map((ic, i) => {
      const where = `${i + 1}번째 아이콘`;
      if (!ic || typeof ic !== 'object' || typeof ic.key !== 'string' || !ICON_KEY.test(ic.key)) fail(`${where}: key 가 올바르지 않습니다`);
      if (seen.has(ic.key)) fail(`${where}: 중복된 아이콘 key`);
      seen.add(ic.key);
      const label = typeof ic.label === 'string' ? ic.label.trim() : '';
      if (!label || label.length > 20) fail(`${where}: 이름은 1~20자여야 합니다`);
      const img = checkImage(ic.img, imageIds, `${where}(${label})`);
      if (!img) fail(`${where}(${label}): 아이콘 이미지가 없습니다`);
      return { key: ic.key, label, img };
    });
}

function checkColor(c, where) {
  if (c == null || c === '') return '#FFFFFF';
  if (typeof c !== 'string' || !COLOR.test(c)) fail(`${where}: 배경색은 #RRGGBB 형식이어야 합니다`);
  return c.toUpperCase();
}

/**
 * 관리자 화면에서 받은 상태를 검증해 저장할 형태로 돌려준다. 잘못되면 한국어 메시지로 throw.
 * @param {any} input
 * @param {Set<string>} appIconKeys 앱에 들어 있는 아이콘 키 (branding/icons.json)
 * @param {Set<string>} imageIds 업로드돼 있는 이미지 id
 */
export function validateState(input, appIconKeys, imageIds) {
  if (!input || typeof input !== 'object') fail('요청 형식이 올바르지 않습니다');
  const icons = checkIcons(input.icons, appIconKeys, imageIds);
  // 올린 아이콘도 일정에 고를 수 있다. 그 아이콘이 들어간 앱 업데이트를 받기 전 기기는 기본 아이콘을 쓴다.
  const iconKeys = new Set([...appIconKeys, ...icons.map((ic) => ic.key)]);
  const list = input.schedules;
  if (!Array.isArray(list)) fail('일정 목록이 없습니다');
  if (list.length > MAX_SCHEDULES) fail(`일정은 최대 ${MAX_SCHEDULES}개까지 저장할 수 있습니다`);
  const seen = new Set();
  const schedules = list.map((s, i) => {
    const where = `${i + 1}번째 일정`;
    if (!s || typeof s !== 'object') fail(`${where}: 형식이 올바르지 않습니다`);
    const id = typeof s.id === 'string' && SCHEDULE_ID.test(s.id) ? s.id : crypto.randomUUID();
    if (seen.has(id)) fail(`${where}: 중복된 일정 id`);
    seen.add(id);
    const title = typeof s.title === 'string' ? s.title.trim() : '';
    if (!title || title.length > 50) fail(`${where}: 제목은 1~50자여야 합니다`);
    const start = Date.parse(s.start);
    const end = Date.parse(s.end);
    if (!Number.isFinite(start) || !Number.isFinite(end)) fail(`${where}(${title}): 시작·종료 시각을 입력하세요`);
    if (end <= start) fail(`${where}(${title}): 종료 시각이 시작 시각보다 늦어야 합니다`);
    if (!iconKeys.has(s.icon)) fail(`${where}(${title}): 앱에 없는 아이콘입니다`);
    return {
      id,
      title,
      start: new Date(start).toISOString(),
      end: new Date(end).toISOString(),
      icon: s.icon,
      splash: checkImage(s.splash, imageIds, `${where}(${title})`),
      bg: checkColor(s.bg, `${where}(${title})`),
    };
  });
  schedules.sort((a, b) => a.start.localeCompare(b.start));
  return {
    schedules,
    icons,
    defaultSplash: checkImage(input.defaultSplash, imageIds, '기본 스플래시'),
    defaultBg: checkColor(input.defaultBg, '기본 스플래시'),
    updatedAt: new Date().toISOString(),
  };
}

/** 지금 적용되는 일정: 기간 안의 일정 중 시작이 가장 늦은 것 (앱도 같은 규칙으로 고른다) */
export function activeSchedule(schedules, now = Date.now()) {
  let pick = null;
  for (const s of schedules) {
    if (Date.parse(s.start) <= now && now < Date.parse(s.end)) {
      if (!pick || Date.parse(s.start) >= Date.parse(pick.start)) pick = s;
    }
  }
  return pick;
}

/** 앱이 받아 가는 공개 설정. 끝난 일정은 빼고, 앱이 오프라인에서도 고를 수 있게 남은 일정을 모두 준다. */
export function publicConfig(state, origin, now = Date.now()) {
  const splash = (id, bg) => (id ? { url: `${origin}/img/${id}`, bg } : null);
  return {
    v: 1,
    updatedAt: state.updatedAt,
    defaultIcon: 'default',
    defaultSplash: splash(state.defaultSplash, state.defaultBg),
    schedules: state.schedules
      .filter((s) => Date.parse(s.end) > now)
      .map((s) => ({ id: s.id, start: s.start, end: s.end, icon: s.icon, splash: splash(s.splash, s.bg) })),
  };
}

/** 저장된 상태가 참조하는 이미지 id */
export function referencedImages(state) {
  const ids = new Set();
  if (state.defaultSplash) ids.add(state.defaultSplash);
  for (const s of state.schedules) if (s.splash) ids.add(s.splash);
  for (const ic of state.icons ?? []) ids.add(ic.img);
  return ids;
}
