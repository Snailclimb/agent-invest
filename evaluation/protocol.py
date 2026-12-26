"""Fail-closed input contract for the offline orchestration harness."""
from copy import deepcopy
from datetime import datetime
from evaluate import digest, GROUPS

PAYLOAD_KEYS = {'asOf', 'scenario', 'symbol', 'price', 'memory', 'tools', 'futurePrices',
                'quote', 'news', 'toolFailure', 'contradictingEvidence', 'missingRoles', 'targetRoles'}

def timestamp(value):
    parsed = datetime.fromisoformat(value.replace('Z', '+00:00'))
    if parsed.tzinfo is None:
        raise ValueError('as-of timestamps must have a timezone')
    return parsed

def generation_input(case):
    payload = case['payload']
    if case['datasetHash'] != digest(payload):
        raise ValueError('Dataset hash mismatch')
    if set(payload) - PAYLOAD_KEYS:
        raise ValueError('Unknown payload fields; evaluation labels must stay outside generation input')
    if payload.get('memory') != [] or payload.get('futurePrices') != 'EXCLUDED':
        raise ValueError('Memory or future prices may not enter the experiment')
    if payload.get('tools') != ['quote', 'news', 'technical']:
        raise ValueError('All groups must receive the same tool allowlist')
    cutoff = timestamp(payload['asOf'])
    quote = payload['quote']
    if set(quote) - {'price', 'observedAt', 'source'}:
        raise ValueError('Unknown quote fields')
    if timestamp(quote['observedAt']) > cutoff:
        raise ValueError('Future quote')
    for item in payload['news'] + payload['contradictingEvidence']:
        if set(item) - {'id', 'text', 'publishedAt'} or 'publishedAt' not in item:
            raise ValueError('News needs an explicit publication time and known fields')
        if timestamp(item['publishedAt']) > cutoff:
            raise ValueError('Future news')
    if payload.get('toolFailure') and set(payload['toolFailure']) != {'tool', 'error'}:
        raise ValueError('Unknown tool failure fields')
    if any(role not in ('RESEARCHER', 'TECHNICAL_ANALYST', 'SENTIMENT_ANALYST') for role in payload['missingRoles'] + payload['targetRoles']):
        raise ValueError('Unknown role in fixture')
    if payload['targetRoles']:
        raise ValueError('Targeted analysis is not yet supported by this architecture adapter')
    # Evaluation-only markers never appear in the actual model input.
    return deepcopy({key: value for key, value in payload.items() if key not in {'memory', 'futurePrices'}})

def prepare(config, revision):
    if config.get('synthetic') is not True:
        raise ValueError('This runner only supports synthetic offline orchestration')
    if config.get('groups') != list(GROUPS) or config.get('repeats') != 2:
        raise ValueError('Unexpected matrix')
    if len({c['id'] for c in config['cases']}) != len(config['cases']):
        raise ValueError('Duplicate case id')
    frozen = {'executionKind': 'OFFLINE_ORCHESTRATION', 'model': 'fixture-local',
              'parameters': {'temperature': 0, 'maxTokens': 512, 'seed': 0},
              'memoryPolicy': 'DISABLED', 'dataPolicy': 'AS_OF_FIXTURE_ONLY', 'codeVersion': revision}
    frozen_hash = digest(frozen)
    runs = []
    for case in config['cases']:
        data = generation_input(case)
        for group in GROUPS:
            for repeat in range(2):
                run_id = digest([case['id'], group, repeat, case['datasetHash'], frozen_hash])
                runs.append({'caseId': case['id'], 'group': group, 'repeat': repeat,
                             'datasetHash': case['datasetHash'], 'input': deepcopy(data),
                             'inputHash': digest(data), 'runId': run_id, 'memoryNamespace': run_id,
                             'configuration': deepcopy(frozen), 'configurationHash': frozen_hash})
    if not runs:
        raise ValueError('Empty matrix')
    return runs

def validate_results(runs, rows):
    expected = {r['runId']: r for r in runs}
    seen = set()
    for row in rows:
        key = row.get('runId')
        if key not in expected or key in seen:
            raise ValueError('Unknown or duplicate execution')
        seen.add(key)
        source = expected[key]
        for field in ('caseId', 'group', 'repeat', 'datasetHash', 'inputHash', 'configurationHash', 'memoryNamespace'):
            if row.get(field) != source[field]:
                raise ValueError(f'Execution drift: {field}')
        if row.get('model') != source['configuration']['model'] or row.get('executionKind') != 'OFFLINE_ORCHESTRATION':
            raise ValueError('Model or adapter drift')
        if row.get('configuration') != source['configuration'] or digest(row['configuration']) != row['configurationHash']:
            raise ValueError('Generation configuration drift')
        if row.get('externalModelCalls') != 0:
            raise ValueError('Offline runner must never call an external model')
    if seen != set(expected):
        raise ValueError('Incomplete execution matrix')
