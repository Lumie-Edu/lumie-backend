import importlib.util
from pathlib import Path
import sys
import unittest

sys.dont_write_bytecode = True

checker_path = Path(__file__).with_name("check-changed-coverage.py")
spec = importlib.util.spec_from_file_location("changed_coverage", checker_path)
checker = importlib.util.module_from_spec(spec)
spec.loader.exec_module(checker)


class JavaRenameEquivalenceTest(unittest.TestCase):
    def test_moved_names_and_formatting_keep_the_code_equivalent(self):
        before = """class AssistantController {
    AssistantData read( Long id ){ return service.findAssistantData(id); }
}
"""
        after = """class ChatbotController {
  ChatbotData read(Long id) { return service.findChatbotData(id); }
}
"""
        self.assertEqual(
            checker.unchanged_line_numbers(before, after, (("Assistant", "Chatbot"),)),
            {1, 2, 3},
        )

    def test_condition_route_and_string_content_changes_are_still_compared(self):
        before = '''if (id >= 3) return service.findAssistantData(id);
return "/assistant/turns";
return "prefix  suffix";
'''
        after = '''if (id > 3) return service.findChatbotData(id);
return "/chatbot/actions";
return "prefix suffix";
'''
        self.assertEqual(
            checker.unchanged_line_numbers(
                before, after, (("Assistant", "Chatbot"), ("assistant", "chatbot"))
            ),
            set(),
        )

    def test_a_renamed_sql_relation_keeps_its_text_block_spacing(self):
        before = 'sql = """\n   SELECT * FROM academy_assistant_turns\n""";'
        after = 'sql = """\n   SELECT * FROM chatbot_turns\n""";'
        self.assertEqual(
            checker.unchanged_line_numbers(before, after, (("academy_assistant", "chatbot"),)),
            {1, 2, 3},
        )

    def test_operator_and_multiline_literal_changes_are_not_formatting(self):
        before = 'value = x + +y;\nreturn """\n  retained spacing\n""";\n'
        after = 'value = x++y;\nreturn """\n retained spacing\n""";\n'
        self.assertEqual(checker.unchanged_line_numbers(before, after, ()), {2, 4})


class JavaExtractionEquivalenceTest(unittest.TestCase):
    def test_matches_moved_blocks_only_when_the_source_no_longer_contains_them(self):
        service_head = "class Service {\n"
        body = "int result = source.read();\nresult = clamp(result);\nreturn result;\n"
        source = service_head + body + "}\n"
        destination = "class Adapter {\n" + body + "}\n"
        self.assertEqual(checker.extracted_line_numbers(source, service_head + "}\n", destination), {2, 3, 4})
        self.assertEqual(checker.extracted_line_numbers(source, source, destination), set())
        self.assertEqual(checker.extracted_line_numbers(source, service_head + "}\n",
                                                         destination.replace("clamp", "invert")), set())


if __name__ == "__main__":
    unittest.main()
