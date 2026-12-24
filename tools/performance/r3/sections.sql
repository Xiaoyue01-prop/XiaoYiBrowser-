-- Summit R3.0: collect Summit marker slices of the exact target process with their track.
-- Run with: trace_processor_shell -q tools/performance/r3/sections.sql FILE.pftrace
-- Nested slices are intentionally returned separately; summit_r3.py computes
-- inclusive and exclusive durations without adding parent and child twice.
-- Only process.name = 'com.example.webedge' is accepted; renderer/other processes
-- and other app lifecycles (multiple upid) must not be merged into one operation.
SELECT s.id AS id,
       s.ts AS ts,
       s.dur AS dur,
       s.name AS name,
       COALESCE(s.parent_id, 0) AS parent_id,
       s.track_id AS track_id,
       COALESCE(t.name, '') AS thread_name,
       p.upid AS upid,
       p.name AS process_name
FROM slice AS s
LEFT JOIN thread_track AS tt ON tt.id = s.track_id
LEFT JOIN thread AS t ON t.utid = tt.utid
LEFT JOIN process AS p ON p.upid = t.upid
WHERE s.name GLOB 'Summit *'
  AND s.dur >= 0
  AND p.name = 'com.example.webedge'
ORDER BY s.ts, s.id;
