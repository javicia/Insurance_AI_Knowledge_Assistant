"""Proves the Ollama tuning properties FASE 36 sets actually exist in Spring AI 2.0.0.

The brief forbids inventing configuration properties, and a misspelled one is silent:
Spring Boot binds what it recognises and ignores the rest, so `num-ctx` written as
`numctx` would leave the model at Ollama's own default while the YAML reads as tuned.
This reads the metadata Spring AI ships inside its autoconfigure jar, which is the
same source the IDE and the binder use.
"""

import json
import sys
import zipfile

JAR = (
    "C:/Users/javie/.m2/repository/org/springframework/ai/"
    "spring-ai-autoconfigure-model-ollama/2.0.0/"
    "spring-ai-autoconfigure-model-ollama-2.0.0.jar"
)

WANTED = [
    "spring.ai.ollama.chat.options.num-ctx",
    "spring.ai.ollama.chat.options.num-predict",
    "spring.ai.ollama.chat.options.temperature",
    "spring.ai.ollama.chat.options.top-k",
    "spring.ai.ollama.chat.options.top-p",
    "spring.ai.ollama.chat.options.num-thread",
    "spring.ai.ollama.chat.options.num-batch",
    "spring.ai.ollama.chat.options.keep-alive",
    "spring.ai.ollama.chat.options.model",
]

# Checked as absent, not as an oversight: the embedding side exposes only `model`,
# `keep-alive` and `truncate`, so bge-m3's 8192-token window cannot be narrowed from
# Spring AI. Writing `embedding.options.num-ctx` would bind to nothing and read as if
# the embedding context had been tuned. Its 19-32 token prompts make it a non-issue.
EXPECTED_ABSENT = ["spring.ai.ollama.embedding.options.num-ctx"]

with zipfile.ZipFile(JAR) as z:
    meta = json.loads(z.read("META-INF/spring-configuration-metadata.json"))

known = {p["name"]: p for p in meta.get("properties", [])}

missing = []
for name in WANTED:
    prop = known.get(name)
    if prop is None:
        missing.append(name)
        print(f"MISSING  {name}")
    else:
        kind = prop.get("type", "?").rsplit(".", 1)[-1]
        print(f"OK       {name}  type={kind}  default={prop.get('defaultValue')}")

print(f"\n{len(WANTED) - len(missing)}/{len(WANTED)} chat options verified "
      f"against {JAR.rsplit('/', 1)[1]}")

surprises = [name for name in EXPECTED_ABSENT if name in known]
for name in surprises:
    print(f"UNEXPECTED  {name} now exists - the embedding note above is out of date")
for name in EXPECTED_ABSENT:
    if name not in known:
        print(f"ABSENT (as documented)  {name}")

sys.exit(1 if missing or surprises else 0)
