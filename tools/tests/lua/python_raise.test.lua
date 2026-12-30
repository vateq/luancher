-- Same helpers as a translated mPy assert and raise, with debug removed by the sandbox.
boot([[
local py = __pyruntime()
assert(debug == nil)
local ok, err = pcall(function() py.raise("assertion failed") end)
assert(not ok and err == "sample.mpy:3: assertion failed", err)
ok, err = pcall(function() py.raise(py.ValueError("bad input")) end)
assert(not ok and err == "sample.mpy:5: ValueError: bad input", err)
assert(tostring(py.exception(err)) == "bad input")
]], "sample.mpy")
assert(not send("busy"))
