import importlib.util
import unittest
from pathlib import Path


MODULE_PATH = Path(__file__).parents[1] / "update_xsj_hosts.py"
SPEC = importlib.util.spec_from_file_location("update_xsj_hosts", MODULE_PATH)
assert SPEC is not None and SPEC.loader is not None
sync = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(sync)


def source_with_hosts() -> str:
    statements = [
        f'put(map, "{hostname}", "192.0.2.1", "2001:db8::1");'
        for hostname in sync.HOSTS
    ]
    return "\n".join(statements)


class ParseHostsTest(unittest.TestCase):
    def test_parses_all_expected_hosts_and_ignores_commented_addresses(self) -> None:
        source = source_with_hosts() + """
            // put(map, "e-hentai.org", "203.0.113.99");
            /* put(map, "repo.e-hentai.org", "203.0.113.88"); */
        """

        hosts = sync.parse_hosts(source)

        self.assertEqual(list(sync.HOSTS), list(hosts))
        self.assertEqual(["192.0.2.1", "2001:db8::1"], hosts["e-hentai.org"])

    def test_rejects_missing_hosts(self) -> None:
        source = source_with_hosts().replace(
            'put(map, "raw.githubusercontent.com", "192.0.2.1", "2001:db8::1");',
            "",
        )

        with self.assertRaisesRegex(ValueError, "missing host entries"):
            sync.parse_hosts(source)

    def test_rejects_invalid_addresses(self) -> None:
        source = source_with_hosts().replace("192.0.2.1", "not-an-ip")

        with self.assertRaises(ValueError):
            sync.parse_hosts(source)

    def test_updates_only_the_managed_block_and_is_idempotent(self) -> None:
        source = source_with_hosts()
        original = f"before\n{sync.START_MARKER}\nold mapping\n{sync.END_MARKER}\nafter\n"

        class MemoryTarget:
            content = original

            def read_text(self, encoding: str) -> str:
                return self.content

            def write_text(self, content: str, encoding: str) -> int:
                self.content = content
                return len(content)

        memory = MemoryTarget()

        self.assertTrue(sync.update_target(memory, source, "a" * 40))
        self.assertTrue(memory.content.startswith("before\n" + sync.START_MARKER))
        self.assertTrue(memory.content.endswith(sync.END_MARKER + "\nafter\n"))
        self.assertFalse(sync.update_target(memory, source, "a" * 40))


if __name__ == "__main__":
    unittest.main()
