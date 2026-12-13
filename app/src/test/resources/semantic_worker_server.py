"""Test bridge: reuse imports while rebuilding the owning Worker runtime per request."""
import asyncio
import contextlib
import importlib.util
import json
import sys

with contextlib.redirect_stdout(sys.stderr):
    spec = importlib.util.spec_from_file_location("lumie_semantic_bridge", sys.argv[1])
    helper = importlib.util.module_from_spec(spec)
    sys.modules[spec.name] = helper
    spec.loader.exec_module(helper)

for line in sys.stdin:
    timings = []
    try:
        # Each input, event loop, HTTP client, model and use case is request-local.
        with contextlib.redirect_stdout(sys.stderr):
            runtime = helper.verified_runtime()
            result = asyncio.run(helper.execute(json.loads(line), http_trace=timings))
            result["runtime"] = runtime
    except Exception as error:
        result = {"ok": False, "errorCode": type(error).__name__}
        if timings:
            result["httpTimings"] = timings
    print(json.dumps(result, ensure_ascii=False), flush=True)
