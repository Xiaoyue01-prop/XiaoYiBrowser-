import assert from 'node:assert/strict';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { Miniflare } from 'miniflare';

const ORIGIN = 'https://live-sense.example';
const FIXTURES_URL = 'https://v3.football.api-sports.io/fixtures?league=24&season=2024';
const STANDINGS_URL = 'https://v3.football.api-sports.io/standings?league=2&season=2024';

const home = { id: 11, name: 'Đội mẫu 1' };
const away = { id: 12, name: 'Đội mẫu 2' };
const kickoff = '2024-12-08T12:00:00+00:00';

function fixture(id, round, status, goals, penalty = null) {
  return {
    league: { id: 24, season: 2024, round },
    fixture: { id, date: kickoff, status: { short: status } },
    teams: { home, away },
    goals,
    score: { penalty },
  };
}

const fixtures = [
  fixture(100, 'Group Stage - 1', 'FT', { home: 2, away: 1 }),
  fixture(102, 'Final', 'PEN', { home: 1, away: 1 }, { home: 4, away: 3 }),
  fixture(101, 'Group Stage - 1', 'NS', { home: null, away: null }),
];

const table = [
  { rank: 2, team: { name: 'CLB mẫu 2' }, all: { played: 8 }, goalsDiff: -1, points: 14 },
  { rank: 1, team: { name: 'CLB mẫu 1' }, all: { played: 8 }, goalsDiff: 9, points: 17 },
];
const standings = [{ league: { id: 2, season: 2024, standings: [table] } }];

function payload(response, errors = []) {
  return Response.json({ response, errors, results: response.length, paging: { current: 1, total: 1 } });
}

function setup(t, respond, { withSecret = true } = {}) {
  const fakeKey = crypto.randomUUID();
  const outbound = [];
  const worker = new Miniflare({
    modules: true,
    scriptPath: fileURLToPath(new URL('worker.mjs', import.meta.url)),
    compatibilityDate: '2026-07-01',
    bindings: withSecret ? { FOOTBALL_API_KEY: fakeKey } : {},
    outboundService(request) {
      outbound.push({
        url: request.url,
        method: request.method,
        secretMatches: request.headers.get('x-apisports-key') === fakeKey,
        forwardedAuthorization: request.headers.has('Authorization'),
      });
      return respond(request, fakeKey);
    },
  });
  t.after(() => worker.dispose());
  return { worker, outbound, fakeKey, read: (path, init) => worker.dispatchFetch(ORIGIN + path, init) };
}

test('fixed fixtures and standings return normalized data and reuse 24-hour cache entries', async t => {
  const { worker, read, outbound } = setup(t, request =>
    request.url === FIXTURES_URL ? payload(fixtures) : payload(standings, {}));
  const schedule = await read('/fixtures', { headers: { Authorization: 'ignored' } });
  assert.equal(schedule.status, 200);
  assert.equal(schedule.headers.get('cache-control'), 'no-store');
  const scheduleBody = await schedule.json();
  assert.deepEqual(scheduleBody, {
    leagueId: 24, season: 2024,
    rounds: [
      {
        round: 'Group Stage - 1',
        matches: [
          { id: 100, kickoff, status: 'FT', home, away, score: { home: 2, away: 1 }, penalties: null },
          { id: 101, kickoff, status: 'NS', home, away, score: { home: null, away: null }, penalties: null },
        ],
      },
      {
        round: 'Final',
        matches: [
          { id: 102, kickoff, status: 'PEN', home, away, score: { home: 1, away: 1 }, penalties: { home: 4, away: 3 } },
        ],
      },
    ],
  });
  const ranking = await read('/standings');
  assert.equal(ranking.status, 200);
  const rankingBody = await ranking.json();
  assert.deepEqual(rankingBody, {
    leagueId: 2, season: 2024,
    standings: [
      { rank: 1, team: 'CLB mẫu 1', played: 8, goalDifference: 9, points: 17 },
      { rank: 2, team: 'CLB mẫu 2', played: 8, goalDifference: -1, points: 14 },
    ],
  });
  assert.deepEqual(await (await read('/fixtures')).json(), scheduleBody);
  assert.deepEqual(await (await read('/standings')).json(), rankingBody);
  assert.deepEqual(outbound, [FIXTURES_URL, STANDINGS_URL].map(url =>
    ({ url, method: 'GET', secretMatches: true, forwardedAuthorization: false })));

  const { default: cache } = await worker.getCaches();
  for (const route of ['/fixtures', '/standings']) {
    const stored = await cache.match(ORIGIN + '/_live-sense-cache/v1' + route);
    assert.equal(stored?.headers.get('cache-control'), 'public, max-age=86400');
  }
});

test('provider HTTP/JSON failures are redacted, returned as errors and retried', async t => {
  const failures = [
    key => new Response(key, { status: 429 }),
    () => Response.redirect('https://untrusted.example/'),
    key => payload([], { requests: key }),
    () => payload([], []),
    () => new Response('not JSON'),
    () => payload([{ ...fixtures[0], goals: {} }]),
  ];
  const failureCount = failures.length;
  const { read, outbound, fakeKey } = setup(t, (_, key) =>
    failures.length ? failures.shift()(key) : payload(fixtures));
  for (let attempt = 0; attempt < failureCount; attempt++) {
    const result = await read('/fixtures');
    assert.equal(result.status, 502);
    assert.equal(result.headers.get('cache-control'), 'no-store');
    const body = await result.text();
    assert.ok(!body.includes(fakeKey));
    assert.deepEqual(JSON.parse(body), { error: 'football_upstream_error' });
  }
  assert.equal((await read('/fixtures')).status, 200);
  assert.equal((await read('/fixtures')).status, 200);
  assert.equal(outbound.length, failureCount + 1);
  assert.ok(outbound.every(request => request.url === FIXTURES_URL));
});

test('ambiguous standings are rejected and a later single table is accepted', async t => {
  let first = true;
  const { read, outbound } = setup(t, () => {
    if (!first) return payload(standings);
    first = false;
    return payload([{ league: { id: 2, season: 2024, standings: [table, table] } }]);
  });
  assert.equal((await read('/standings')).status, 502);
  assert.equal((await read('/standings')).status, 200);
  assert.equal((await read('/standings')).status, 200);
  assert.equal(outbound.length, 2);
});

test('arbitrary paths, queries and methods never reach the provider', async t => {
  const { read, outbound } = setup(t, () => payload(fixtures));
  assert.equal((await read('/anything')).status, 404);
  assert.equal((await read('/fixtures?league=999&season=2025')).status, 400);
  assert.equal((await read('/standings?url=https://example.com')).status, 400);
  const withoutGet = await read('/fixtures', { method: 'POST' });
  assert.equal(withoutGet.status, 405);
  assert.equal(withoutGet.headers.get('allow'), 'GET');
  assert.deepEqual(outbound, []);
});

test('missing secret is reported without an upstream call', async t => {
  const { read, outbound } = setup(t, () => payload(fixtures), { withSecret: false });
  const result = await read('/fixtures');
  assert.equal(result.status, 503);
  assert.deepEqual(await result.json(), { error: 'football_api_unavailable' });
  assert.deepEqual(outbound, []);
});

test('C1 knockout reads fixed C1 fixtures, keeps only knockout rounds and preserves unknown slots', async t => {
  const c1Url = 'https://v3.football.api-sports.io/fixtures?league=2&season=2024';
  const c1Fixture = (id, round, teams = { home, away }) => ({
    ...fixture(id, round, 'FT', { home: 2, away: 1 }),
    league: { id: 2, season: 2024, round },
    teams,
  });
  const c1Fixtures = [
    c1Fixture(50, 'Play-offs'),
    c1Fixture(51, 'League Stage - 1'),
    c1Fixture(52, 'Knockout Round Play-offs'),
    c1Fixture(53, 'Round of 16'),
    c1Fixture(54, 'Quarter-finals'),
    c1Fixture(55, 'Semi-finals'),
    c1Fixture(56, 'Final', { home: { id: null, name: null }, away }),
  ];
  let responded = false;
  const { worker, read, outbound } = setup(t, request => {
    if (request.url === c1Url) {
      if (!responded) {
        responded = true;
        return payload(c1Fixtures.slice(0, 2));
      }
      return payload(c1Fixtures);
    }
    return request.url === FIXTURES_URL ? payload(fixtures) : payload(standings);
  });
  assert.equal((await read('/fixtures/c1?league=24')).status, 400);
  assert.equal((await read('/fixtures/c1')).status, 502);
  const knockout = await read('/fixtures/c1');
  assert.equal(knockout.status, 200);
  const body = await knockout.json();
  assert.equal(body.leagueId, 2);
  assert.equal(body.season, 2024);
  assert.deepEqual(body.rounds.map(round => [round.stage, round.matches[0].id]), [
    ['playoff', 52], ['round_of_16', 53], ['quarter_final', 54], ['semi_final', 55], ['final', 56],
  ]);
  assert.equal(body.rounds.at(-1).matches[0].home, null);
  assert.deepEqual(await (await read('/fixtures/c1')).json(), body);
  assert.equal((await (await read('/fixtures')).json()).leagueId, 24);
  assert.equal((await (await read('/standings')).json()).standings[0].rank, 1);
  assert.deepEqual(outbound.map(request => request.url), [c1Url, c1Url, FIXTURES_URL, STANDINGS_URL]);
  assert.ok(outbound.every(request => request.secretMatches));
  const { default: cache } = await worker.getCaches();
  const stored = await cache.match(ORIGIN + '/_live-sense-cache/v1/fixtures/c1');
  assert.equal(stored?.headers.get('cache-control'), 'public, max-age=86400');
});
