import copy
import json
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch

from sources import (
    GitSource,
    LocalSource,
    known_location_variance,
    validate_tolerances,
)


class ValidateTolerancesTest(unittest.TestCase):
    def test_accepts_valid_metadata(self):
        metadata = {
            "defaultAllowedIncreaseRatio": 0.005,
            "reports": {
                "client/streamingResponse[OkHttp]": {
                    "locations": {
                        "OkHttpEngine.kt": {
                            "knownVarianceBytes": 278528,
                            "reason": "Known scheduler variance",
                            "reference": "allocation-benchmark/3.5.0.md",
                        }
                    }
                }
            },
        }

        self.assertIs(metadata, validate_tolerances(metadata))

    def test_accepts_nonnegative_integer_minimum_without_mutation(self):
        for minimum in (0, 1, 65536):
            with self.subTest(minimum=minimum):
                metadata = {
                    "defaultAllowedIncreaseRatio": 0.005,
                    "defaultMinimumAllowedIncreaseBytes": minimum,
                }
                original = copy.deepcopy(metadata)
                self.assertIs(metadata, validate_tolerances(metadata))
                self.assertEqual(original, metadata)

    def test_rejects_invalid_minimum(self):
        for minimum in (-1, 1.0, True, False, None, "100", [], {}):
            with self.subTest(minimum=minimum):
                with self.assertRaisesRegex(ValueError, "defaultMinimumAllowedIncreaseBytes"):
                    validate_tolerances({
                        "defaultAllowedIncreaseRatio": 0.005,
                        "defaultMinimumAllowedIncreaseBytes": minimum,
                    })

    def test_rejects_unknown_keys(self):
        for extra in (
            {"unknown": 1},
            {"reports": {"scenario[Engine]": {"unknown": 1}}},
            {"reports": {"scenario[Engine]": {"locations": {"Source.kt": {
                "knownVarianceBytes": 1, "reason": "Known variance", "unknown": 1,
            }}}}},
        ):
            with self.subTest(extra=extra):
                with self.assertRaises(ValueError):
                    validate_tolerances({"defaultAllowedIncreaseRatio": 0.005, **extra})

    def test_rejects_missing_default_ratio(self):
        with self.assertRaisesRegex(ValueError, "defaultAllowedIncreaseRatio"):
            validate_tolerances({"reports": {}})

    def test_rejects_negative_default_ratio(self):
        with self.assertRaisesRegex(ValueError, "defaultAllowedIncreaseRatio"):
            validate_tolerances({"defaultAllowedIncreaseRatio": -0.1})

    def test_rejects_negative_variance(self):
        with self.assertRaisesRegex(ValueError, "knownVarianceBytes"):
            validate_tolerances(
                {
                    "defaultAllowedIncreaseRatio": 0.005,
                    "reports": {
                        "scenario[Engine]": {
                            "locations": {
                                "Source.kt": {
                                    "knownVarianceBytes": -1,
                                    "reason": "Known variance",
                                }
                            }
                        }
                    },
                }
            )

    def test_rejects_blank_reason(self):
        with self.assertRaisesRegex(ValueError, "reason"):
            validate_tolerances(
                {
                    "defaultAllowedIncreaseRatio": 0.005,
                    "reports": {
                        "scenario[Engine]": {
                            "locations": {
                                "Source.kt": {
                                    "knownVarianceBytes": 1,
                                    "reason": " ",
                                }
                            }
                        }
                    },
                }
            )


class KnownLocationVarianceTest(unittest.TestCase):
    def test_server_aliases_fall_back_in_both_directions(self):
        variance = {"knownVarianceBytes": 123, "reason": "Known variance"}
        for legacy in ("helloWorld[Netty]", "http2/helloWorld[Jetty]"):
            for requested, stored in ((legacy, f"server/{legacy}"), (f"server/{legacy}", legacy)):
                with self.subTest(requested=requested, stored=stored):
                    metadata = {"reports": {stored: {"locations": {"Source.kt": variance}}}}
                    self.assertIs(variance, known_location_variance(metadata, requested, "Source.kt"))

    def test_exact_report_takes_precedence_even_if_location_is_absent(self):
        for requested, alternate in (
            ("helloWorld[Netty]", "server/helloWorld[Netty]"),
            ("server/helloWorld[Netty]", "helloWorld[Netty]"),
        ):
            with self.subTest(requested=requested):
                exact = {"knownVarianceBytes": 1}
                metadata = {"reports": {
                    requested: {"locations": {"Exact.kt": exact}},
                    alternate: {"locations": {"Source.kt": {"knownVarianceBytes": 2}}},
                }}
                self.assertIs(exact, known_location_variance(metadata, requested, "Exact.kt"))
                self.assertIsNone(known_location_variance(metadata, requested, "Source.kt"))

    def test_client_paths_are_not_reinterpreted(self):
        for requested, stored in (
            ("client/helloWorld[CIO]", "helloWorld[CIO]"),
            ("client/helloWorld[CIO]", "server/client/helloWorld[CIO]"),
            ("client-plugins/defaultRequest", "server/client-plugins/defaultRequest"),
            ("client-plugins/defaultRequest", "client/defaultRequest"),
            ("client/defaultRequest", "client-plugins/defaultRequest"),
        ):
            with self.subTest(requested=requested, stored=stored):
                variance = {"knownVarianceBytes": 1}
                metadata = {"reports": {stored: {"locations": {"Source.kt": variance}}}}
                self.assertIsNone(known_location_variance(metadata, requested, "Source.kt"))
                self.assertIs(variance, known_location_variance(metadata, stored, "Source.kt"))

    def test_missing_metadata_returns_none(self):
        self.assertIsNone(known_location_variance({}, "server/helloWorld[Netty]", "Source.kt"))


SUMMARY_PATHS = (
    "helloWorld[CIO].json",
    "http2/helloWorld[Jetty].json",
    "server/helloWorld[Netty].json",
    "server/http2/helloWorld[Jetty].json",
    "client/helloWorld[CIO].json",
    "client-plugins/defaultRequest.json",
    "client-plugins/nested/responseValidation.json",
    "server/reports_sites_summary[Netty].json",
    "server/_sites_directory/summary[Netty].json",
)
EXCLUDED_PATHS = (
    "helloWorld[CIO]_sites.json",
    "server/http2/helloWorld[Jetty]_sites.json",
    "client-plugins/defaultRequest_sites.json",
    "server/notes.txt",
)


class LocalSourceListFilesTest(unittest.TestCase):
    def test_recursively_lists_summary_paths_relative_to_subdir(self):
        with tempfile.TemporaryDirectory() as directory:
            for name in SUMMARY_PATHS + EXCLUDED_PATHS:
                path = Path(directory, name)
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text("[]")
            source = LocalSource(directory)
            self.assertCountEqual(SUMMARY_PATHS, source.list_files(""))
            self.assertCountEqual(
                [name.removeprefix("server/") for name in SUMMARY_PATHS if name.startswith("server/")],
                source.list_files("server"),
            )
            self.assertEqual(["helloWorld[Jetty].json"], source.list_files("server/http2"))
            self.assertCountEqual(
                ["defaultRequest.json", "nested/responseValidation.json"],
                source.list_files("client-plugins"),
            )
            self.assertEqual([], source.list_files("missing"))
            self.assertEqual([], source.list_files("server/notes.txt"))


class GitSourceListFilesTest(unittest.TestCase):
    def test_recursively_lists_summary_paths_relative_to_subdir(self):
        source = GitSource.__new__(GitSource)
        source.ref = "test-ref"
        source.data_root = "allocation-benchmark/allocations/main"
        for subdir in ("", "server", "server/http2", "client-plugins"):
            prefix = f"{subdir}/" if subdir else ""
            tree_paths = [
                name.removeprefix(prefix)
                for name in SUMMARY_PATHS + EXCLUDED_PATHS
                if name.startswith(prefix)
            ]
            expected = [name.removeprefix(prefix) for name in SUMMARY_PATHS if name.startswith(prefix)]
            with self.subTest(subdir=subdir), patch("sources.subprocess.check_output") as check_output:
                check_output.return_value = "\n".join(tree_paths).encode()
                self.assertCountEqual(expected, source.list_files(subdir))
                check_output.assert_called_once()
                self.assertEqual(
                    ["git", "ls-tree", "-r", "--name-only", f"test-ref:{source.data_root}/{subdir}".rstrip("/")],
                    check_output.call_args.args[0],
                )

    def test_missing_subdirectory_returns_empty_list(self):
        source = GitSource.__new__(GitSource)
        source.ref = "test-ref"
        source.data_root = "allocations"
        with patch("sources.subprocess.check_output", side_effect=subprocess.CalledProcessError(128, "git")):
            self.assertEqual([], source.list_files("missing"))


class SiteCompatibilityTests:
    def test_server_sites_fall_back_in_both_directions(self):
        for legacy in ("helloWorld[Netty]", "http2/helloWorld[Jetty]"):
            for requested, stored in ((legacy, f"server/{legacy}"), (f"server/{legacy}", legacy)):
                with self.subTest(requested=requested, stored=stored):
                    self.write_sites(stored, [{"source": "fallback"}])
                    self.assertEqual([{"source": "fallback"}], self.source.load_sites(requested))
                    self.remove_sites(stored)

    def test_exact_path_takes_precedence_in_both_directions(self):
        self.write_sites("helloWorld[Netty]", [{"source": "legacy"}])
        self.write_sites("server/helloWorld[Netty]", [{"source": "current"}])
        self.assertEqual([{"source": "legacy"}], self.source.load_sites("helloWorld[Netty]"))
        self.assertEqual([{"source": "current"}], self.source.load_sites("server/helloWorld[Netty]"))

    def test_empty_site_list_at_exact_path_does_not_fall_back(self):
        self.write_sites("helloWorld[Netty]", [{"source": "legacy"}])
        self.write_sites("server/helloWorld[Netty]", [])
        self.assertEqual([], self.source.load_sites("server/helloWorld[Netty]"))

    def test_missing_sites_preserve_required_and_optional_behavior(self):
        for scenario in ("missing[Netty]", "server/http2/missing[Jetty]", "client/missing[CIO]", "client-plugins/missing"):
            with self.subTest(scenario=scenario):
                self.assertEqual([], self.source.load_sites(scenario, required=False))
                with self.assertRaisesRegex(FileNotFoundError, "not found"):
                    self.source.load_sites(scenario)

    def test_client_paths_are_not_reinterpreted(self):
        for requested, stored in (
            ("client/helloWorld[CIO]", "helloWorld[CIO]"),
            ("client/helloWorld[CIO]", "server/client/helloWorld[CIO]"),
            ("client-plugins/defaultRequest", "server/client-plugins/defaultRequest"),
            ("client-plugins/defaultRequest", "client/defaultRequest"),
            ("client/defaultRequest", "client-plugins/defaultRequest"),
        ):
            with self.subTest(requested=requested, stored=stored):
                self.write_sites(stored, [{"source": "unrelated"}])
                self.assertEqual([], self.source.load_sites(requested, required=False))
                with self.assertRaises(FileNotFoundError):
                    self.source.load_sites(requested)
                self.assertEqual([{"source": "unrelated"}], self.source.load_sites(stored))
                self.remove_sites(stored)

    def write_sites(self, scenario, sites):
        self.write_raw(scenario, json.dumps(sites).encode())


class LocalSourceSitesTest(SiteCompatibilityTests, unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)
        self.source = LocalSource(directory.name)

    def write_raw(self, scenario, raw):
        path = self.root / f"{scenario}_sites.json"
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(raw)

    def remove_sites(self, scenario):
        (self.root / f"{scenario}_sites.json").unlink()


class GitSourceSitesTest(SiteCompatibilityTests, unittest.TestCase):
    def setUp(self):
        self.source = GitSource.__new__(GitSource)
        self.source.ref = "test-ref"
        self.source.data_root = "allocation-benchmark/allocations/main"
        self.files = {}
        exists = patch.object(self.source, "_exists", side_effect=lambda path: path in self.files)
        show = patch.object(self.source, "_show", side_effect=self.show_file)
        exists.start()
        show.start()
        self.addCleanup(exists.stop)
        self.addCleanup(show.stop)

    def show_file(self, path):
        if path not in self.files:
            raise subprocess.CalledProcessError(128, "git show")
        return self.files[path]

    def write_raw(self, scenario, raw):
        self.files[f"{self.source.data_root}/{scenario}_sites.json"] = raw

    def remove_sites(self, scenario):
        del self.files[f"{self.source.data_root}/{scenario}_sites.json"]


if __name__ == "__main__":
    unittest.main()
