"""Descriptive fixture trace statistics, never model quality or causal attribution."""
from collections import Counter, defaultdict
from math import ceil, isfinite
from evaluate import GROUPS


def number(value):
    if isinstance(value, bool) or not isinstance(value, (int, float)) or not isfinite(value) or value < 0:
        raise ValueError('Invalid trace measurement')
    return value


def trace_metrics(rows):
    result = {}
    for group in GROUPS:
        subset = [row for row in rows if row['group'] == group]
        buckets = defaultdict(list)
        repeated = 0
        traced = 0
        calls = 0
        for row in subset:
            if 'callRecords' not in row or 'toolRecords' not in row:
                continue
            traced += 1
            if row['calls'] != len(row['callRecords']):
                raise ValueError('Call count differs from trace')
            calls += len(row['callRecords'])
            for call in row['callRecords']:
                length = number(call['outputCharacters'])
                band = '0-499' if length < 500 else '500-1999' if length < 2000 else '2000+'
                buckets[(call['role'], call['status'], band)].append(number(call['elapsedMs']))
            # Same tool and frozen evidence within one run, including cross-role requests.
            keys = Counter((tool['tool'], tool['inputHash']) for tool in row['toolRecords'])
            repeated += sum(count - 1 for count in keys.values())
        result[group] = {
            'terminalStatuses': dict(Counter(row['status'] for row in subset)),
            'failureTypes': dict(Counter(row.get('failureType', 'UNSPECIFIED') for row in subset if row['status'] == 'FAILED')),
            'traceCoverage': traced / len(subset) if subset else None,
            'recordedModelCalls': calls if traced else None,
            'repeatedFixtureToolRequests': repeated if traced else None,
            'roleLatency': [{'role': role, 'status': status, 'outputCharacters': band, 'calls': len(values),
                             'p50Ms': sorted(values)[ceil(len(values) * .5) - 1],
                             'p95Ms': sorted(values)[ceil(len(values) * .95) - 1]}
                            for (role, status, band), values in sorted(buckets.items())],
            'factualAssessment': None,
            'citationAssessment': None,
            'errorPropagationAssessment': None,
        }
    return result
