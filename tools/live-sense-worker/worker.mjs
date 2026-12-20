const API_ORIGIN = 'https://v3.football.api-sports.io';
const CACHE_TTL = 24 * 60 * 60;

const routes = new Map([
  ['/fixtures', { leagueId: 24, season: 2024, normalize: normalizeFixtures }],
  ['/fixtures/c1', { upstreamPath: '/fixtures', leagueId: 2, season: 2024, normalize: normalizeC1Knockout }],
  ['/standings', { leagueId: 2, season: 2024, normalize: normalizeStandings }],
]);

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    const route = routes.get(url.pathname);
    if (!route) return response({ error: 'not_found' }, 404);
    if (request.method !== 'GET') {
      return response({ error: 'method_not_allowed' }, 405, { Allow: 'GET' });
    }
    if (url.search) return response({ error: 'query_not_allowed' }, 400);

    const apiKey = env.FOOTBALL_API_KEY?.trim();
    if (!apiKey) return response({ error: 'football_api_unavailable' }, 503);

    const cache = caches.default;
    const cacheKey = new Request(new URL(`/_live-sense-cache/v1${url.pathname}`, url.origin));
    try {
      const hit = await cache.match(cacheKey);
      if (hit?.ok) return clientResponse(hit);
    } catch {
      // A cache outage must not prevent a fresh read.
    }

    const { leagueId, season, normalize } = route;
    let data;
    try {
      const upstreamUrl = new URL(route.upstreamPath ?? url.pathname, API_ORIGIN);
      upstreamUrl.search = new URLSearchParams({ league: String(leagueId), season: String(season) });
      const upstream = await fetch(upstreamUrl, {
        headers: { Accept: 'application/json', 'x-apisports-key': apiKey },
        redirect: 'manual',
        cache: 'no-store',
        signal: AbortSignal.timeout(10_000),
      });
      requireData(upstream.ok);
      const payload = await upstream.json();
      const entries = readEntries(payload);
      data = { leagueId, season, ...normalize(entries, leagueId, season) };
    } catch {
      // The provider may include credentials or request details in an error body.
      return response({ error: 'football_upstream_error' }, 502);
    }

    const stored = Response.json(data, { headers: { 'Cache-Control': `public, max-age=${CACHE_TTL}` } });
    try {
      await cache.put(cacheKey, stored.clone());
    } catch {
      // The normalized response is still usable if the cache write fails.
    }
    return clientResponse(stored);
  },
};

function response(value, status, headers = {}) {
  return Response.json(value, { status, headers: { 'Cache-Control': 'no-store', ...headers } });
}

function clientResponse(stored) {
  return new Response(stored.body, {
    headers: { 'Content-Type': 'application/json; charset=utf-8', 'Cache-Control': 'no-store' },
  });
}

function requireData(condition) {
  if (!condition) throw new Error('Invalid football response');
}

function readEntries(payload) {
  const errors = payload?.errors;
  requireData(errors !== null && typeof errors === 'object' && Object.keys(errors).length === 0);
  const entries = payload.response;
  requireData(Array.isArray(entries) && entries.length > 0);
  if (payload.results !== undefined) requireData(payload.results === entries.length);
  if (payload.paging !== undefined) {
    requireData(payload.paging?.current === 1 && payload.paging?.total === 1);
  }
  return entries;
}

function nonBlank(value) {
  return typeof value === 'string' && value.trim().length > 0;
}

function isNonNegativeInt(value) {
  return Number.isSafeInteger(value) && value >= 0;
}

function checkLeague(league, leagueId, season) {
  requireData(league?.id === leagueId && league?.season === season);
}

function teamDetails(team) {
  requireData(isNonNegativeInt(team?.id) && nonBlank(team?.name));
  return { id: team.id, name: team.name };
}

function scorePair(pair) {
  requireData(
    (pair?.home === null || isNonNegativeInt(pair?.home)) &&
    (pair?.away === null || isNonNegativeInt(pair?.away))
  );
  return { home: pair.home, away: pair.away };
}

function normalizeFixtures(entries, leagueId, season, readTeam = teamDetails) {
  const rounds = new Map();
  const ids = new Set();
  for (const item of entries) {
    checkLeague(item?.league, leagueId, season);
    const round = item.league.round;
    const fixture = item.fixture;
    requireData(nonBlank(round) && isNonNegativeInt(fixture?.id) && !ids.has(fixture.id));
    requireData(nonBlank(fixture.date) && Number.isFinite(Date.parse(fixture.date)));
    requireData(nonBlank(fixture.status?.short));
    ids.add(fixture.id);

    const match = {
      id: fixture.id,
      kickoff: fixture.date,
      status: fixture.status.short,
      home: readTeam(item.teams?.home),
      away: readTeam(item.teams?.away),
      score: scorePair(item.goals),
      penalties: item.score?.penalty == null ? null : scorePair(item.score.penalty),
    };
    if (!rounds.has(round)) rounds.set(round, []);
    rounds.get(round).push(match);
  }
  return { rounds: Array.from(rounds, ([round, matches]) => ({ round, matches })) };
}

const c1Stages = new Map([
  ['knockout round play-offs', 'playoff'],
  ['knockout phase play-offs', 'playoff'],
  ['knockout play-offs', 'playoff'],
  ['round of 16', 'round_of_16'],
  ['quarter-finals', 'quarter_final'],
  ['semi-finals', 'semi_final'],
  ['final', 'final'],
]);

function c1Stage(round) {
  return typeof round === 'string' ? c1Stages.get(round.trim().toLowerCase()) : undefined;
}

function normalizeC1Knockout(entries, leagueId, season) {
  const knockout = entries.filter(item => {
    checkLeague(item?.league, leagueId, season);
    requireData(nonBlank(item.league.round));
    return c1Stage(item.league.round) !== undefined;
  });
  const { rounds } = normalizeFixtures(knockout, leagueId, season, team => {
    // An unnamed slot from the provider stays unknown until a real team ID is supplied.
    if (team === null || (team && (team.id === null || team.id === 0))) return null;
    requireData(Number.isSafeInteger(team?.id) && team.id > 0);
    return teamDetails(team);
  });
  requireData(rounds.length > 0);
  return { rounds: rounds.map(round => ({ ...round, stage: c1Stage(round.round) })) };
}

function normalizeStandings(entries, leagueId, season) {
  requireData(entries.length === 1);
  const league = entries[0]?.league;
  checkLeague(league, leagueId, season);
  const tables = league.standings;
  requireData(Array.isArray(tables) && tables.length === 1 && Array.isArray(tables[0]) && tables[0].length > 0);
  const ranks = new Set();
  const standings = tables[0].map(row => {
    requireData(Number.isSafeInteger(row?.rank) && row.rank > 0 && !ranks.has(row.rank));
    requireData(nonBlank(row.team?.name) && isNonNegativeInt(row.all?.played));
    requireData(Number.isSafeInteger(row.goalsDiff) && Number.isSafeInteger(row.points));
    ranks.add(row.rank);
    return { rank: row.rank, team: row.team.name, played: row.all.played, goalDifference: row.goalsDiff, points: row.points };
  });
  standings.sort((a, b) => a.rank - b.rank);
  return { standings };
}
