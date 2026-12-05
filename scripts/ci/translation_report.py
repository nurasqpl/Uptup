#!/usr/bin/env python3
"""Annotations about the translation of a game: what eerecomp did, and what the generated folder holds.

    python3 scripts/ci/translation_report.py <game name>

Reads games/<name>/eerecomp.log (written by scripts/port.sh translate) and generated/<name>/. Prints GitHub
annotations (the run's logs cannot be read from outside GitHub, the annotations can) and a summary for the job.
A missing table.cpp with units present is a warning: the APK then has no generated code.
"""
import os
import sys

MAX = 2800  # characters per annotation: the API keeps about 4 KB of each one


def escape(text):
    return text.replace('%', '%25').replace('\r', '%0D').replace('\n', '%0A')


def annotate(kind, title, text):
    for start in range(0, len(text), MAX):
        print(f"::{kind} title={title}::{escape(text[start:start + MAX])}")


def main(argv):
    if len(argv) != 2:
        print(__doc__.strip(), file=sys.stderr)
        return 2
    name = argv[1]
    log_path = os.path.join('games', name, 'eerecomp.log')
    gen = os.path.join('generated', name)
    lines = []

    if os.path.exists(log_path):
        with open(log_path, encoding='utf-8', errors='replace') as f:
            log = f.read().splitlines()
        summary = [l for l in log if l.startswith('== eerecomp') or l.startswith('eerecomp exit')]
        lines.append(f'translations (eerecomp): {sum(1 for l in summary if l.startswith("== eerecomp"))}')
        lines += summary[-40:]
        failed = [i for i, l in enumerate(log) if l.startswith('eerecomp exit') and not l.startswith('eerecomp exit 0,')]
        if failed:
            i = failed[-1]
            lines.append('--- last failed translation: the lines before its exit status')
            lines += log[max(0, i - 40):i + 1]
    else:
        lines.append(f'no {log_path}: port.sh did not translate, or it is an older version')

    files = sorted(os.listdir(gen)) if os.path.isdir(gen) else []
    cpp = [f for f in files if f.endswith('.cpp')]
    units = [f for f in cpp if f not in ('table.cpp', 'vu1_table.cpp') and not f.startswith('vu1_')]
    table = 'table.cpp' in files
    vu_table = 'vu1_table.cpp' in files
    lines.append(f'generated/{name}: {len(files)} files, {len(units)} unit files, {len(cpp) - len(units)} other .cpp')
    lines.append(f'table.cpp (register_generated_code): {"yes" if table else "NO"}')
    lines.append('vu1_table.cpp (register_generated_vu): '
                 + ('yes' if vu_table else 'no (no VU programs recorded, or none translated)'))

    text = '\n'.join(lines)
    annotate('warning' if (units and not table) else 'notice', 'translation', text)
    summary_path = os.environ.get('GITHUB_STEP_SUMMARY')
    if summary_path:
        with open(summary_path, 'a', encoding='utf-8') as out:
            out.write('## Translation check\n\n```\n' + text + '\n```\n')
    return 0


if __name__ == '__main__':
    sys.exit(main(sys.argv))
