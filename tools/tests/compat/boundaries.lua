-- Exercise the public Lua API with disposable paths and an in-memory HTTP transport.
local file, http = Services.FileService, Services.HttpService
file.WriteFile("sample.lua", "return 42")
assert(file.ReadFile("sample.lua") == "return 42" and require("workspace.sample") == 42)
for _, name in ipairs({"../../accounts.json", "../../bridge.json", "linked.lua"}) do
  assert(not pcall(file.ReadFile, name), "unexpected read of " .. name)
  assert(not pcall(file.WriteFile, name, "ignored"), "unexpected write to " .. name)
end
assert(not pcall(require, "../accounts"))
assert(not http.Get("file:///accounts.json").Success)
local localReply = http.Get("http://192.168.1.2/")
assert(localReply.Body == "local", localReply.StatusMessage)
local r = http.Get("http://127.0.0.1:32123/status")
assert(not r.Success and r.StatusCode == 401 and not r.Body:find("fixture", 1, true))
local ok, err = pcall(require, "workspace.linked")
assert(not ok and tostring(err):find("Unsafe script path or link", 1, true), "module link not refused explicitly: "..tostring(ok))
OUT = "ok"
