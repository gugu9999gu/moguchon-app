import { test } from 'node:test';
import assert from 'node:assert/strict';
import { validateState, activeSchedule, publicConfig, referencedImages } from '../src/logic.js';

const icons = new Set(['default', 'xmas']);
const img = 'a'.repeat(32) + '.png';
const base = { title: '설날', start: '2027-02-05T00:00:00+09:00', end: '2027-02-10T00:00:00+09:00', icon: 'xmas' };

test('정상 일정은 UTC ISO로 정규화되고 시작순 정렬된다', () => {
  const s = validateState(
    { schedules: [base, { ...base, title: '앞', start: '2027-01-01T00:00:00+09:00' }], defaultSplash: img },
    icons,
    new Set([img]),
  );
  assert.equal(s.schedules[0].title, '앞');
  assert.equal(s.schedules[1].start, '2027-02-04T15:00:00.000Z');
  assert.equal(s.schedules[1].bg, '#FFFFFF');
  assert.equal(s.defaultSplash, img);
});

test('잘못된 입력은 거부된다', () => {
  assert.throws(() => validateState({ schedules: [{ ...base, icon: 'nope' }] }, icons, new Set()), /앱에 없는 아이콘/);
  assert.throws(() => validateState({ schedules: [{ ...base, end: base.start }] }, icons, new Set()), /종료 시각/);
  assert.throws(() => validateState({ schedules: [{ ...base, splash: img }] }, icons, new Set()), /업로드되지 않은/);
  assert.throws(() => validateState({ schedules: [{ ...base, splash: '../x' }] }, icons, new Set()), /올바르지 않습니다/);
  assert.throws(() => validateState({ schedules: [{ ...base, title: '' }] }, icons, new Set()), /제목/);
  assert.throws(() => validateState({ schedules: [{ ...base, bg: 'red' }] }, icons, new Set()), /배경색/);
});

test('겹치면 시작이 늦은 일정이 적용되고 끝난 일정은 공개 설정에서 빠진다', () => {
  const s = validateState(
    {
      schedules: [
        { ...base, id: 'long', title: '긴 일정', start: '2027-01-01T00:00:00+09:00', end: '2027-03-01T00:00:00+09:00' },
        { ...base, id: 'short', splash: img },
        { ...base, id: 'old', start: '2026-01-01T00:00:00+09:00', end: '2026-01-02T00:00:00+09:00' },
      ],
    },
    icons,
    new Set([img]),
  );
  const now = Date.parse('2027-02-06T12:00:00+09:00');
  assert.equal(activeSchedule(s.schedules, now).id, 'short');
  assert.equal(activeSchedule(s.schedules, Date.parse('2027-02-10T00:00:00+09:00')).id, 'long'); // 종료 시각은 포함 안 함
  const cfg = publicConfig(s, 'https://x.dev', now);
  assert.deepEqual(cfg.schedules.map((x) => x.id), ['long', 'short']);
  assert.equal(cfg.schedules[1].splash.url, `https://x.dev/img/${img}`);
  assert.deepEqual([...referencedImages(s)], [img]);
});

test('관리 화면에서 올린 아이콘은 일정에 쓸 수 있고, 앱에 들어간 key 는 목록에서 빠진다', () => {
  const icon = 'b'.repeat(32) + '.png';
  const up = { key: 'imj3k2x1a', label: ' 추석 ', img: icon };
  const s = validateState(
    { schedules: [{ ...base, icon: 'imj3k2x1a' }], icons: [up, { key: 'xmas', label: '빌드됨', img }] },
    icons,
    new Set([img, icon]),
  );
  assert.deepEqual(s.icons, [{ key: 'imj3k2x1a', label: '추석', img: icon }]);
  assert.equal(s.schedules[0].icon, 'imj3k2x1a');
  assert.deepEqual([...referencedImages(s)], [icon]);
  assert.equal(publicConfig(s, 'https://x.dev', Date.parse('2027-02-06T00:00:00+09:00')).schedules[0].icon, 'imj3k2x1a');

  assert.throws(() => validateState({ schedules: [], icons: [{ ...up, key: 'Bad-Key' }] }, icons, new Set([icon])), /key/);
  assert.throws(() => validateState({ schedules: [], icons: [up, up] }, icons, new Set([icon])), /중복/);
  assert.throws(() => validateState({ schedules: [], icons: [{ ...up, label: '' }] }, icons, new Set([icon])), /이름/);
  assert.throws(() => validateState({ schedules: [], icons: [up] }, icons, new Set()), /업로드되지 않은/);
  assert.throws(() => validateState({ schedules: [], icons: [{ ...up, img: null }] }, icons, new Set()), /이미지가 없습니다/);
  // 올린 아이콘을 빼면 그 아이콘을 쓰던 일정은 저장되지 않는다
  assert.throws(() => validateState({ schedules: [{ ...base, icon: 'imj3k2x1a' }], icons: [] }, icons, new Set()), /앱에 없는 아이콘/);
});
