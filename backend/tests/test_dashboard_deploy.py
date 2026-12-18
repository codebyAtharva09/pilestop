import io
import sys
import unittest
import zipfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "dashboard"))
import deploy  # noqa: E402


class DeployTests(unittest.TestCase):
    def test_zip_contains_the_site_and_the_written_config(self):
        z = zipfile.ZipFile(io.BytesIO(deploy.build_zip("https://abc.execute-api.ap-south-1.amazonaws.com/")))
        names = set(z.namelist())
        self.assertTrue({"index.html", "app.js", "lib.js", "style.css", "corridor.json", "config.js"} <= names)
        self.assertIn("demo/index.json", names)
        self.assertIn("apiUrl: 'https://abc.execute-api.ap-south-1.amazonaws.com'", z.read("config.js").decode())

    def test_api_url_cannot_break_out_of_the_js_string(self):
        self.assertNotIn("'; alert(1); '", deploy.config_js("x'; alert(1); '").split("apiUrl: ")[1].strip("' };\n"))
        self.assertEqual(deploy.config_js("a\\b'c").count("'"), 2)

    def test_outputs_are_read_into_a_dict(self):
        class CF:
            def describe_stacks(self, StackName):
                return {"Stacks": [{"Outputs": [{"OutputKey": "ApiUrl", "OutputValue": "u"},
                                                {"OutputKey": "AmplifyAppId", "OutputValue": "d1"}]}]}
        self.assertEqual(deploy.outputs(CF(), "KohraAlert"), {"ApiUrl": "u", "AmplifyAppId": "d1"})


if __name__ == "__main__":
    unittest.main()
