# SPDX-License-Identifier: GPL-2.0-or-later
import runpy
import unittest
from pathlib import Path

qa = runpy.run_path(str(Path(__file__).with_name('qa_candidate.py')))


class CandidateTest(unittest.TestCase):
    def test_pair(self):
        base = dict(digest=qa['BASE'], version=3, permissions={'a'}, signer='test')
        stage = dict(base, digest='stage')
        qa['compatible'](base, stage)
        for change in (dict(digest=qa['BASE']), dict(signer='different'), dict(version=2),
                       dict(permissions={'a', 'extra'})):
            with self.subTest(change=change), self.assertRaises(ValueError):
                qa['compatible'](base, dict(stage, **change))
        with self.assertRaises(ValueError):
            qa['compatible'](stage, dict(stage, digest='other'))
