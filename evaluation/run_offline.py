"""Execute production strategies against test-only model and tool boundaries."""
import argparse
import json
import subprocess
from pathlib import Path
from evaluate import manifest, save, summarize
from protocol import prepare, validate_results
from trace_metrics import trace_metrics


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--manifest')
    parser.add_argument('--out', required=True)
    args = parser.parse_args()
    root = Path(__file__).resolve().parent.parent
    config = json.loads(Path(args.manifest).read_text()) if args.manifest else manifest(5)
    revision = subprocess.check_output(['git', 'describe', '--always', '--dirty', '--abbrev=40'], cwd=root, text=True).strip()
    runs = prepare(config, revision)
    out = Path(args.out).resolve()
    out.mkdir(parents=True, exist_ok=False)
    save(out / 'manifest.json', config)
    save(out / 'runs.json', runs)
    command = [str(root / 'mvnw'), '-q', 'test', '-pl', 'agent-invest-agent', '-am',
               '-Dtest=OfflineArchitectureEvaluationTest', '-Dsurefire.failIfNoSpecifiedTests=false',
               f'-Dagentinvest.evaluation.input={out / "runs.json"}',
               f'-Dagentinvest.evaluation.output={out / "raw.jsonl"}']
    with (out / 'maven.log').open('w') as log:
        subprocess.run(command, cwd=root, stdout=log, stderr=subprocess.STDOUT, check=True, timeout=600)
    rows = [json.loads(line) for line in (out / 'raw.jsonl').read_text().splitlines() if line.strip()]
    validate_results(runs, rows)
    report = summarize(config, rows)
    report['executionKind'] = 'OFFLINE_ORCHESTRATION'
    report['traceMetrics'] = trace_metrics(rows)
    report['limitations'] = ['Synthetic model and tool boundaries; not a ReAct or provider test',
                            'No factual assessment or human ratings; token usage and cost unknown']
    save(out / 'report.json', report)
    print(json.dumps({'runs': len(rows), 'report': str(out / 'report.json')}, ensure_ascii=False))


if __name__ == '__main__':
    main()
