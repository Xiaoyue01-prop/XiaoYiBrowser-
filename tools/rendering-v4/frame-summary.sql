-- Run with trace_processor_shell -q frame-summary.sql FILE.pftrace.
-- One record per app surface frame token and process, using the longest matching slice.
-- Jank is the FrameTimeline classification, not a sum of invalidate() requests.
WITH surface_frames AS (
  SELECT slices.upid,
         slices.surface_frame_token,
         MAX(slices.dur) AS duration_ns,
         MAX(CASE WHEN slices.jank_type IN ('', 'Unknown') OR slices.jank_type IS NULL
                  THEN 0 ELSE 1 END) AS classified,
         MAX(CASE WHEN slices.jank_type NOT IN ('', 'Unknown', 'None')
                  THEN 1 ELSE 0 END) AS janky,
         MAX(CASE WHEN INSTR(LOWER(slices.jank_type), 'deadline missed') > 0
                  THEN 1 ELSE 0 END) AS deadline_missed
  FROM actual_frame_timeline_slice AS slices
  JOIN process ON process.upid = slices.upid
  WHERE process.name = 'com.example.webedge'
    AND slices.surface_frame_token >= 0
    AND slices.dur > 0
  GROUP BY slices.upid, slices.surface_frame_token
),
ranked AS (
  SELECT *,
         ROW_NUMBER() OVER (ORDER BY duration_ns) AS rank,
         COUNT(*) OVER () AS sample_count
  FROM surface_frames
)
SELECT COUNT(*) AS surface_frames,
       COALESCE(SUM(classified), 0) AS classified_frames,
       COALESCE(SUM(janky), 0) AS janky_frames,
       COALESCE(SUM(deadline_missed), 0) AS deadline_missed_frames,
       ROUND(100.0 * SUM(janky) / NULLIF(SUM(classified), 0), 2) AS jank_percent,
       ROUND(MAX(CASE WHEN rank = (sample_count * 50 + 99) / 100 THEN duration_ns END) / 1e6, 3) AS p50_ms,
       ROUND(MAX(CASE WHEN rank = (sample_count * 90 + 99) / 100 THEN duration_ns END) / 1e6, 3) AS p90_ms,
       ROUND(MAX(CASE WHEN rank = (sample_count * 95 + 99) / 100 THEN duration_ns END) / 1e6, 3) AS p95_ms,
       ROUND(MAX(CASE WHEN rank = (sample_count * 99 + 99) / 100 THEN duration_ns END) / 1e6, 3) AS p99_ms,
       ROUND(MAX(duration_ns) / 1e6, 3) AS longest_ms
FROM ranked;
