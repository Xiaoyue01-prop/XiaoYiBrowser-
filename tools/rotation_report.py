#!/usr/bin/env python3
"""Read Summit Rotation TXT or legacy logcat; elapsed timestamps, never infer OS rotation animation start/end."""
import argparse
import collections
import pathlib


def parse(lines):
    for line in lines:
        if 'SROT ' not in line:
            continue
        fields = dict(token.split('=', 1) for token in line.split('SROT ', 1)[1].split() if '=' in token)
        try:
            fields['t_us'] = int(fields['t_us'])
            fields['session'] = int(fields['session'])
            if 'event' in fields:
                yield fields
        except (KeyError, ValueError):
            continue


def ms(a, b):
    return (a['t_us'] - b['t_us']) / 1000


def report(events):
    sessions = collections.defaultdict(list)
    for event in events:
        sessions[event['session']].append(event)
    if not sessions:
        print('No SROT events. Start Rotation Lab, perform the test, stop and export TXT.')
        return
    for session, rows in sessions.items():
        rows.sort(key=lambda e: e['t_us'])
        print(f'\nSESSION {session}')
        baseline = next((e for e in rows if e['event'] == 'START'), {})
        if baseline:
            print(f"  autoRotate={baseline.get('autoRotate')} sensor={baseline.get('sensor')} refreshHz={baseline.get('refreshHz')}")
        # Group callback pairs only for separated trials (pause >=2s between rotations).
        anchors = []
        orientation = baseline.get('config')
        for row in rows:
            kind = row['event']
            candidate = kind == 'DISPLAY_CALLBACK'
            if kind == 'CONFIG_ENTER':
                new = row.get('newConfig')
                candidate = orientation is not None and new != orientation
                orientation = new
            if candidate and (not anchors or ms(row, anchors[-1]) > 700):
                anchors.append(row)
        for i, anchor in enumerate(anchors, 1):
            # Sensor angles are samples, not a hardware threshold or predicted snapshot timestamp.
            lo = anchor['t_us'] - 1000000
            hi = min(anchor['t_us'] + 700000, anchors[i]['t_us'] - 1 if i < len(anchors) else float('inf'))
            print(f"\n  Rotation {i}: zero = first observed callback ({anchor['event']})")
            window = [r for r in rows if lo <= r['t_us'] <= hi]
            for r in window:
                if r['event'] in {'SENSOR','SENSOR_UNKNOWN'} or r['t_us'] >= anchor['t_us'] and r['event'] not in {'START','STOP'}:
                    details = ' '.join(f'{k}={v}' for k,v in r.items() if k not in {'session','t_us','event'})
                    print(f"    {ms(r,anchor):+9.3f} ms  {r['event']:18} {details}")
        if not anchors:
            print('  No observed display/config orientation change.')
        requests = {}
        print('\n  Rail morph durations (request -> morph settled; excludes extra open stretch)')
        for r in rows:
            k = r['event']; rail = r.get('rail')
            if k == 'RAIL_REQUEST':
                requests[rail] = r
            elif k in {'RAIL_SETTLED','RAIL_INTERRUPTED','RAIL_SNAP'} and rail in requests:
                start = requests.pop(rail)
                print(f"    {'OPEN' if start.get('show')=='true' else 'CLOSE':5} {ms(r,start):8.3f} ms  {k}")
        for start in requests.values():
            print(f"    rail={start.get('rail')} unfinished in capture (not a duration)")
    print('\nPRE_DRAW = app pre-draw. FRAME_COMMIT = submitted HWUI frame, not panel presentation.')
    print('Negative sensor times are relative to first app callback, NOT Android snapshot/rotation start.')
    print('Group assumes isolated turns >=2s apart; use raw log for rapid turns or missing callbacks.')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('log', type=pathlib.Path)
    args = parser.parse_args()
    with args.log.open(encoding='utf-8', errors='replace') as f:
        report(parse(f))
