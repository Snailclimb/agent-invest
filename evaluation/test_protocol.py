from copy import deepcopy
import unittest
from evaluate import digest, manifest
from protocol import prepare, validate_results
from trace_metrics import trace_metrics


class ProtocolTest(unittest.TestCase):
    def test_matrix_is_frozen_and_isolated(self):
        config = manifest(5)
        runs = prepare(config, 'revision')
        self.assertEqual(len(runs), 30)
        self.assertEqual(len({r['memoryNamespace'] for r in runs}), 30)
        self.assertEqual(len({r['configurationHash'] for r in runs}), 1)
        self.assertNotIn('futurePrices', runs[0]['input'])
        runs[0]['input']['quote']['price'] = 900
        self.assertNotEqual(runs[1]['input']['quote']['price'], 900)
        self.assertNotEqual(config['cases'][0]['payload']['quote']['price'], 900)

    def test_unsafe_or_unsupported_inputs_fail_before_execution(self):
        for mutate in (
            lambda p: p.update(memory=['prior']),
            lambda p: p.update(label='future return'),
            lambda p: p['quote'].update(observedAt='2026-10-01T00:00:00+08:00'),
            lambda p: p['news'][0].update(publishedAt='2026-10-01T00:00:00+08:00'),
            lambda p: p.update(targetRoles=['TECHNICAL_ANALYST']),
        ):
            config = manifest(1)
            mutate(config['cases'][0]['payload'])
            config['cases'][0]['datasetHash'] = digest(config['cases'][0]['payload'])
            with self.assertRaises(ValueError): prepare(config, 'revision')

    def test_configuration_and_complete_matrix_are_verified(self):
        runs = prepare(manifest(1), 'revision')
        rows = [{**r, 'model': 'fixture-local', 'executionKind': 'OFFLINE_ORCHESTRATION', 'externalModelCalls': 0} for r in runs]
        validate_results(runs, rows)
        for field, value in [('model', 'other'), ('inputHash', 'changed'), ('memoryNamespace', 'shared'), ('externalModelCalls', 1)]:
            changed = deepcopy(rows)
            changed[0][field] = value
            with self.assertRaises(ValueError): validate_results(runs, changed)
        changed = deepcopy(rows)
        changed[0]['configuration']['parameters']['temperature'] = 1
        with self.assertRaises(ValueError): validate_results(runs, changed)
        for changed in (rows[:-1], rows + rows[:1]):
            with self.assertRaises(ValueError): validate_results(runs, changed)

    def test_trace_metrics_preserve_failures_and_unknown_assessments(self):
        row = {'group': 'single', 'status': 'FAILED', 'failureType': 'FixtureFailure', 'calls': 1,
               'callRecords': [{'role': 'RESEARCHER', 'status': 'COMPLETED', 'elapsedMs': 2, 'outputCharacters': 100}],
               'toolRecords': [{'tool': 'news', 'inputHash': 'same'}] * 2}
        result = trace_metrics([row])['single']
        self.assertEqual(result['terminalStatuses'], {'FAILED': 1})
        self.assertEqual(result['repeatedFixtureToolRequests'], 1)
        self.assertIsNone(result['factualAssessment'])
        self.assertEqual(result['roleLatency'][0]['p95Ms'], 2)
        self.assertIsNone(trace_metrics([{'group': 'single', 'status': 'COMPLETED'}])['single']['recordedModelCalls'])
        row['callRecords'][0]['elapsedMs'] = True
        with self.assertRaises(ValueError): trace_metrics([row])
