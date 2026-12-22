import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path


REPOSITORY = Path(__file__).parents[4]
SCRIPT = Path(__file__).with_name("compute_diff.py")


class ComputeDiffJsonTest(unittest.TestCase):
    def test_outputs_structured_json(self):
        result = subprocess.run(
            [
                sys.executable,
                SCRIPT,
                "--baseline",
                "main",
                "HEAD..HEAD",
                "--json",
            ],
            cwd=REPOSITORY,
            check=True,
            capture_output=True,
            text=True,
        )

        output = json.loads(result.stdout)

        self.assertEqual(1, output["schemaVersion"])
        self.assertEqual("git", output["comparison"]["mode"])
        self.assertEqual("main", output["comparison"]["oldBaseline"])
        self.assertEqual("main", output["comparison"]["newBaseline"])
        self.assertTrue(output["reports"])
        for report in output["reports"]:
            self.assertEqual(report["oldTotal"], report["newTotal"])
            self.assertEqual(0, report["rawDelta"])
            self.assertTrue(report["passed"])
            self.assertEqual([], report["locations"])

    def compare_local(self, old, new, metadata):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            allocation_root = root / "allocation-benchmark" / "allocations"
            for directory, reports in [
                (allocation_root / "main", old),
                (root / "allocation-benchmark" / "build" / "allocations", new),
            ]:
                directory.mkdir(parents=True)
                for name, locations in reports.items():
                    path = directory / name
                    path.parent.mkdir(parents=True, exist_ok=True)
                    path.write_text(json.dumps({
                        "data": {name: {"locationSize": size} for name, size in locations.items()},
                    }))
            (allocation_root / "tolerances.json").write_text(json.dumps(metadata))
            result = subprocess.run(
                [sys.executable, SCRIPT, "--baseline", "main", "--local", "--json"],
                cwd=root,
                check=True,
                capture_output=True,
                text=True,
            )
            return json.loads(result.stdout)

    def test_applies_minimum_and_ratio_allowances_with_kotlin_rounding(self):
        cases = [
            (7400, 7444, 0.005, 64, 64, 0),
            (7400, 7465, 0.005, 64, 64, 1),
            (10000, 10101, 0.01, 64, 100, 1),
            (100, 103, 0.025, 0, 3, 0),
        ]
        for old_size, new_size, ratio, minimum, allowance, unexpected in cases:
            with self.subTest(old=old_size, new=new_size, ratio=ratio, minimum=minimum):
                output = self.compare_local(
                    {"server/scenario[Engine].json": {"Source.kt": old_size}},
                    {"server/scenario[Engine].json": {"Source.kt": new_size}},
                    {"defaultAllowedIncreaseRatio": ratio, "defaultMinimumAllowedIncreaseBytes": minimum},
                )
                report, = output["reports"]
                self.assertEqual(minimum, output["comparison"]["defaultMinimumAllowedIncreaseBytes"])
                self.assertEqual(allowance, report["defaultTolerance"])
                self.assertEqual(new_size - old_size, report["rawDelta"])
                self.assertEqual(unexpected, report["unexpectedIncrease"])
                self.assertEqual(unexpected == 0, report["passed"])

    def test_missing_minimum_preserves_historical_zero_default(self):
        output = self.compare_local(
            {"scenario[Engine].json": {"Source.kt": 1000}},
            {"scenario[Engine].json": {"Source.kt": 1001}},
            {"defaultAllowedIncreaseRatio": 0},
        )
        report, = output["reports"]
        self.assertEqual(0, output["comparison"]["defaultMinimumAllowedIncreaseBytes"])
        self.assertEqual(0, report["defaultTolerance"])
        self.assertEqual(1, report["unexpectedIncrease"])

    def test_consumes_variance_only_when_net_increase_exceeds_minimum(self):
        for other_size, consumed, unexpected in [(2344, 0, 0), (2400, 32, 4)]:
            with self.subTest(other_size=other_size):
                output = self.compare_local(
                    {"server/scenario[Engine].json": {"Known.kt": 5000, "Other.kt": 2400}},
                    {"server/scenario[Engine].json": {"Known.kt": 5100, "Other.kt": other_size}},
                    {
                        "defaultAllowedIncreaseRatio": 0.005,
                        "defaultMinimumAllowedIncreaseBytes": 64,
                        "reports": {"server/scenario[Engine]": {"locations": {
                            "Known.kt": {"knownVarianceBytes": 32, "reason": "Test variance"},
                        }}},
                    },
                )
                report, = output["reports"]
                self.assertEqual(64, report["defaultTolerance"])
                self.assertEqual(100 + other_size - 2400, report["rawDelta"])
                self.assertEqual(consumed, report["knownVarianceConsumed"])
                self.assertEqual(unexpected, report["unexpectedIncrease"])
                known = next(location for location in report["locations"] if location["sourceFile"] == "Known.kt")
                self.assertEqual(consumed > 0, known["knownVariance"]["relevant"])

    def test_discovers_all_groups_protocols_and_engine_free_plugins(self):
        names = [
            "server/helloWorld[Netty]",
            "server/http2/helloWorld[Netty]",
            "client/helloWorld[Apache]",
            "client/http2/helloWorld[Apache]",
            "client-plugins/jsonRoundTrip",
            "client-plugins/anotherPlugin",
        ]
        summaries = {f"{name}.json": {"Source.kt": 1000} for name in names}
        summaries["client-plugins/anotherPlugin_sites.json"] = {}
        output = self.compare_local(summaries, summaries, {"defaultAllowedIncreaseRatio": 0})

        self.assertEqual(set(names), {report["name"] for report in output["reports"]})
        for report in output["reports"]:
            self.assertEqual(0, report["rawDelta"])
            self.assertTrue(report["passed"])
            if report["suite"] == "client-plugins":
                self.assertIsNone(report["engine"])

    def test_server_directory_move_is_not_an_allocation_change(self):
        output = self.compare_local(
            {
                "helloWorld[CIO].json": {"Source.kt": 1000},
                "http2/fileResponse[Jetty].json": {"Source.kt": 2000},
            },
            {
                "server/helloWorld[CIO].json": {"Source.kt": 1000},
                "server/http2/fileResponse[Jetty].json": {"Source.kt": 2000},
            },
            {"defaultAllowedIncreaseRatio": 0},
        )
        self.assertEqual(2, len(output["reports"]))
        for report in output["reports"]:
            self.assertEqual(report["oldTotal"], report["newTotal"])
            self.assertEqual(0, report["rawDelta"])
            self.assertEqual([], report["locations"])

    def test_current_server_path_takes_precedence_over_legacy_duplicate(self):
        output = self.compare_local(
            {
                "scenario[Engine].json": {"Source.kt": 1000},
                "server/scenario[Engine].json": {"Source.kt": 2000},
            },
            {"server/scenario[Engine].json": {"Source.kt": 2000}},
            {"defaultAllowedIncreaseRatio": 0},
        )
        report, = output["reports"]
        self.assertEqual(2000, report["oldTotal"])
        self.assertEqual(0, report["rawDelta"])

    def test_legacy_server_variance_applies_after_directory_move(self):
        output = self.compare_local(
            {"http2/scenario[Jetty].json": {"Source.kt": 1000}},
            {"server/http2/scenario[Jetty].json": {"Source.kt": 1100}},
            {
                "defaultAllowedIncreaseRatio": 0,
                "defaultMinimumAllowedIncreaseBytes": 64,
                "reports": {"http2/scenario[Jetty]": {"locations": {
                    "Source.kt": {"knownVarianceBytes": 40, "reason": "Test variance"},
                }}},
            },
        )
        report, = output["reports"]
        self.assertEqual(100, report["rawDelta"])
        self.assertEqual(40, report["knownVarianceConsumed"])
        self.assertTrue(report["passed"])


if __name__ == "__main__":
    unittest.main()
