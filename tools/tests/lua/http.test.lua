-- No HTTP client is created. Check the Lua/native boundary, including pending and failed requests.
local calls, pending = {}, {}
N.httpStart = function(url, method, body, headers)
  if url == "bad" then return false, "invalid URL" end
  local id = #calls + 1
  calls[id] = { method = method or "GET", body = body, headers = headers or "" }
  pending[id] = true
  return true, id
end
native("httpPoll", function(id)
  if pending[id] then pending[id] = nil return nil end
  return true, 200, "false", { ["Set-Cookie"] = "unused", ["set-cookie2"] = "unused", ["content-type"] = "application/json" }
end)
boot([=[
local h = Services.HttpService
local headers = { ["cOoKiE"] = "unused", ["Cookie2"] = "unused", ["X-Test"] = "keep", ["content-type"] = "old" }
local r = h:RequestAsync({ Url = "https://example.invalid", Method = "PATCH", Body = false, Headers = headers })
assert(r.Success and r.StatusCode == 200 and r.Headers["content-type"] == "application/json")
assert(not r.Headers["Set-Cookie"] and not r.Headers["set-cookie2"])
assert(h.PostAsync("https://example.invalid", "text", "text/plain", headers) == "false")
assert(headers["content-type"] == "old" and headers["Content-Type"] == nil and headers.cOoKiE == "unused")
assert(h:PostJson("https://example.invalid", { test = 1 }) == false)
assert(h:Get("https://example.invalid").Success)
assert(not h.Get("bad").Success and h.Post("bad", "").StatusCode == 0)
assert(not pcall(h.PostAsync, "bad", "text"))
assert(not pcall(h.HttpGetAsync, "bad", true))
assert(not pcall(h.RequestAsync, {Url = "bad", Headers = "bad"}))
h.HttpGetAsync("bad", function(ok, err) assert(not ok and err:find("invalid URL")) callback = true end)
finished = true
]=])
tick(6)
assert(finished and callback and #calls == 4 and not next(pending) and not send("busy"))
assert(calls[1].method == "PATCH" and calls[1].body == "false" and calls[1].headers:find("keep"))
assert(calls[2].headers:find("text/plain") and not calls[2].headers:find("old"))
assert(calls[3].method == "POST" and calls[4].method == "GET")
for _, c in ipairs(calls) do assert(not c.headers:lower():find("cookie")) end
