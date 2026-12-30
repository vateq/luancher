# Check Lua AI answers offline

[ai-eval.json](ai-eval.json) contains 40 English prompts. Each has a stable id, callable requirements and an exampleKey linking to the local reference or recipe. Where relevant, a case also requires specific fields, enum members or UI classes and forbids side effects such as packet replay. Only the prompt is intended for the model. The checker reads saved text locally. It never submits prompts or executes the supplied code.

Run these commands from the repository root with Node.js. The Lua parser is bundled. After editing engine declarations, regenerate the data first with `python tools/gen_api.py --docs-only`.

```sh
node tools/check_ai.js --list
node tools/check_ai.js --self-test
node tools/check_ai.js model-menu saved-answer.md
node tools/check_ai.js position answer.lua
node tools/check_ai.js --batch answers.json
```

Use `-` instead of a file to read UTF-8 from standard input. For a batch, supply a JSON object with one text value per id. A partial batch such as the following reports every omitted answer as missing.

```json
{
  "position": "local player = Services.PlayerService\nprint(player.GetPosition())",
  "distance": "local a = Vector3.new(1,2,3)\nprint(a:DistanceTo(Vector3.new(4,6,3)))"
}
```

The self-test also reads the rendered LUANCHER-FULL.md. It checks each required call in the right section, verifies that its description is present, checks required members and looks for task vocabulary in those descriptions. This is a lexical check, not a measure of model accuracy.

A response can be plain Lua or Markdown with fenced Lua, mLua or unlabelled blocks. Each block is parsed independently as Lua 5.1. All checked blocks must be valid and at least one must contain the complete solution. Line numbers start at the first line of each code block. Exit codes are 0 for pass, 1 for failed checks and 2 for invalid usage or file errors.

The checks follow direct service aliases, named signals, common return types, protected calls and some callback parameters. Comments, quoted code and merely reading a function do not satisfy call requirements. Use literal class names for controls. Computed service keys cannot be verified. Dynamic receivers, call arguments, execution order, unreachable code and the real game result need human review. Review consent, file paths and network destinations before running any answer. A passing self-test measures the checker against known scripts. It does not measure a model.
