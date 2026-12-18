import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import mixin_check  # noqa: E402


class GradlePropertiesTest(unittest.TestCase):
    def test_each_property_becomes_a_gradle_argument(self):
        self.assertEqual(["-Pset.dir=../orthrus-set", "-Pset.mirror="],
                         mixin_check.gradle_properties(["set.dir=../orthrus-set", "set.mirror="]))

    def test_none_given_adds_nothing(self):
        self.assertEqual([], mixin_check.gradle_properties([]))

    def test_a_property_without_a_value_is_refused(self):
        with self.assertRaises(SystemExit):
            mixin_check.gradle_properties(["set.dir"])


if __name__ == "__main__":
    unittest.main()
