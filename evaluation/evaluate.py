"""Offline experiment manifest and strict result accounting; never calls a provider."""
import argparse
import hashlib
import json
import math
from pathlib import Path
from statistics import mean

GROUPS = ('single', 'pipeline', 'debate')
SCENARIOS = ('normal', 'tool_failure', 'conflicting_evidence', 'sparse_news', 'stale_quote', 'missing_role', 'targeted_analysis')

def digest(value):
    return hashlib.sha256(json.dumps(value, sort_keys=True, ensure_ascii=False).encode()).hexdigest()

def manifest(size=30):
    cases = []
    for n in range(size):
        payload = {'asOf': '2026-09-30T15:00:00+08:00', 'scenario': SCENARIOS[n % len(SCENARIOS)],
                   'symbol': f'SYNTHETIC-{n:02d}', 'price': 10 + n, 'memory': [],
                   'tools': ['quote', 'news', 'technical'], 'futurePrices': 'EXCLUDED'}
        scenario = payload['scenario']
        payload['quote'] = {'price': 10 + n, 'observedAt': '2026-09-29T15:00:00+08:00' if scenario == 'stale_quote' else payload['asOf'], 'source': 'fixture'}
        payload['news'] = [] if scenario == 'sparse_news' else [{'id': 'news-1', 'text': '合成公告：收入同比增加 5%。', 'publishedAt': '2026-09-30T09:00:00+08:00'}]
        payload['toolFailure'] = {'tool': 'technical', 'error': 'SOURCE_UNAVAILABLE'} if scenario == 'tool_failure' else None
        payload['contradictingEvidence'] = [{'id': 'news-2', 'text': '合成公告：同口径收入同比减少 5%。', 'publishedAt': '2026-09-30T10:00:00+08:00'}] if scenario == 'conflicting_evidence' else []
        payload['missingRoles'] = ['SENTIMENT_ANALYST'] if scenario == 'missing_role' else []
        payload['targetRoles'] = ['TECHNICAL_ANALYST'] if scenario == 'targeted_analysis' else []
        cases.append({'id': f'case-{n:02d}', 'payload': payload, 'datasetHash': digest(payload)})
    return {'schemaVersion': 1, 'synthetic': True, 'groups': list(GROUPS), 'repeats': 2,
            'modelsMustMatch': True, 'currency': 'CNY', 'cases': cases}

def summarize(config, records):
    if config.get('groups') != list(GROUPS) or config.get('repeats') != 2:
        raise ValueError('Unsupported experiment matrix')
    cases = {c['id']: c for c in config['cases']}
    if not cases or len(cases) != len(config['cases']):
        raise ValueError('Empty or duplicate cases')
    if any(c['datasetHash'] != digest(c['payload']) for c in cases.values()):
        raise ValueError('Manifest payload does not match dataset hash')
    expected = {(c, g, r) for c in cases for g in GROUPS for r in range(2)}
    seen = set()
    models = set()
    for row in records:
        key = (row['caseId'], row['group'], row['repeat'])
        if key not in expected or key in seen:
            raise ValueError(f'Unknown or duplicate run: {key}')
        seen.add(key)
        if row['datasetHash'] != cases[row['caseId']]['datasetHash']:
            raise ValueError('Dataset drift')
        if not row.get('model'):
            raise ValueError('Missing model identity')
        models.add(row['model'])
        if row.get('currency') != config['currency']:
            raise ValueError('Mixed or missing currency')
        if row.get('humanScore') is not None and row['humanScore'] > 8:
            raise ValueError('Human score exceeds rubric maximum')
        if row['status'] not in ('COMPLETED', 'FAILED', 'CANCELLED'):
            raise ValueError('Invalid terminal status')
        if row['status'] == 'COMPLETED' and not row.get('output', '').strip():
            raise ValueError('Completed output is empty')
        for key in ('cost', 'elapsedMs', 'calls', 'inputTokens', 'outputTokens', 'humanScore'):
            value = row.get(key)
            if value is not None and (isinstance(value, bool) or not isinstance(value, (int, float)) or not math.isfinite(value) or value < 0):
                raise ValueError(f'Invalid {key}')
        if row.get('usageComplete') and any(row.get(k) is None for k in ('cost', 'inputTokens', 'outputTokens')):
            raise ValueError('Complete usage requires tokens and cost')
    if seen != expected:
        raise ValueError(f'Incomplete experiment: missing {len(expected - seen)} runs')
    if len(models) != 1:
        raise ValueError('Architecture comparison must use the same model')
    report = {'synthetic': config['synthetic'], 'models': sorted(models), 'groups': {}}
    for group in GROUPS:
        rows = [r for r in records if r['group'] == group]
        latency = sorted(r['elapsedMs'] for r in rows if r.get('elapsedMs') is not None)
        scores = [r['humanScore'] for r in rows if r.get('humanScore') is not None]
        known = [r['cost'] for r in rows if r.get('cost') is not None and r.get('usageComplete')]
        report['groups'][group] = {'runs': len(rows), 'completionRate': mean(r['status'] == 'COMPLETED' for r in rows),
            'knownCost': sum(known), 'unknownCostRuns': len(rows) - len(known),
            'p50Ms': latency[math.ceil(len(latency)*.5)-1] if latency else None,
            'p95Ms': latency[math.ceil(len(latency)*.95)-1] if latency else None,
            'humanScoreMean': mean(scores) if scores else None, 'humanScoreCoverage': len(scores)/len(rows)}
    report['qualityConclusion'] = 'NO_QUALITY_CLAIM' if config['synthetic'] or any(v['humanScoreCoverage'] < 1 for v in report['groups'].values()) else 'REQUIRES_HUMAN_INTERPRETATION'
    return report

def save(path, value):
    Path(path).write_text(json.dumps(value, ensure_ascii=False, indent=2)+'\n')

def selftest_inputs():
    config = manifest(5)
    rows = [{'caseId': c['id'], 'group': g, 'repeat': r, 'datasetHash': c['datasetHash'],
             'model': 'synthetic-selftest', 'status': 'FAILED' if c['payload']['scenario']=='tool_failure' else 'COMPLETED',
             'output': 'Synthetic output; no model was called.', 'calls': 0, 'inputTokens': 0, 'outputTokens': 0,
             'cost': 0, 'currency': 'CNY', 'usageComplete': True, 'elapsedMs': 0, 'humanScore': None}
            for c in config['cases'] for g in GROUPS for r in range(2)]
    return config, rows

def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('command', choices=('manifest', 'selftest', 'summarize'))
    parser.add_argument('--input'); parser.add_argument('--manifest'); parser.add_argument('--out', required=True)
    args = parser.parse_args(); out = Path(args.out); out.mkdir(parents=True, exist_ok=True)
    if args.command == 'manifest':
        save(out/'manifest.json', manifest()); return
    if args.command == 'selftest':
        config, rows = selftest_inputs()
        save(out/'manifest.json', config)
        (out/'raw.jsonl').write_text(''.join(json.dumps(r)+'\n' for r in rows))
    else:
        config = json.loads(Path(args.manifest).read_text())
        rows = [json.loads(line) for line in Path(args.input).read_text().splitlines() if line.strip()]
    save(out/'report.json', summarize(config, rows))

if __name__ == '__main__': main()
