import unittest
from evaluate import manifest, selftest_inputs, summarize

class EvaluationContractTest(unittest.TestCase):
    def setUp(self):
        self.config, self.rows = selftest_inputs()

    def test_failure_is_retained_and_no_quality_claim_is_made(self):
        result = summarize(self.config, self.rows)
        self.assertEqual(result['groups']['single']['completionRate'], .8)
        self.assertEqual(result['qualityConclusion'], 'NO_QUALITY_CLAIM')
    def test_duplicate_missing_and_changed_dataset_are_rejected(self):
        for rows in (self.rows + [self.rows[0]], self.rows[:-1], [{**self.rows[0], 'datasetHash': 'changed'}] + self.rows[1:]):
            with self.assertRaises(ValueError): summarize(self.config, rows)
    def test_unknown_cost_is_not_zero_and_model_or_currency_drift_is_rejected(self):
        rows = [{**r, 'cost': None, 'usageComplete': False} for r in self.rows]
        self.assertEqual(summarize(self.config, rows)['groups']['single']['unknownCostRuns'], 10)
        for field, value in [('model', 'other'), ('currency', 'USD')]:
            with self.assertRaises(ValueError): summarize(self.config, [{**self.rows[0], field: value}]+self.rows[1:])
    def test_changed_manifest_payload_and_duplicate_cases_are_rejected(self):
        import copy
        changed = copy.deepcopy(self.config)
        changed['cases'][0]['payload']['quote']['price'] = 999
        duplicate = copy.deepcopy(self.config)
        duplicate['cases'].append(duplicate['cases'][0])
        wrong_matrix = {**self.config, 'repeats': 3}
        for config in (changed, duplicate, wrong_matrix):
            with self.assertRaises(ValueError): summarize(config, self.rows)

    def test_boolean_measurements_are_rejected(self):
        for field in ('cost', 'elapsedMs', 'calls', 'inputTokens', 'outputTokens', 'humanScore'):
            with self.assertRaises(ValueError):
                summarize(self.config, [{**self.rows[0], field: True}] + self.rows[1:])

    def test_manifest_has_180_runs(self):
        plan = manifest()
        self.assertEqual(len(plan['cases'])*len(plan['groups'])*plan['repeats'], 180)

if __name__ == '__main__': unittest.main()
