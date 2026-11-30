#!/usr/bin/env python3
"""Validate the OpenAPI request, response, parameter and schema examples."""

from datetime import datetime
from pathlib import Path
import re

import yaml
from jsonschema import Draft4Validator, FormatChecker


CONTRACT = Path(__file__).resolve().parents[1] / "openapi" / "openapi.yaml"
FORMATS = FormatChecker()
DATE_TIME = re.compile(
    r"[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(?:\.[0-9]+)?"
    r"(?:Z|[+-](?:[01][0-9]|2[0-3]):[0-5][0-9])",
    re.IGNORECASE,
)


@FORMATS.checks("date-time", raises=ValueError)
def is_date_time(value):
    if not isinstance(value, str):
        return True
    if DATE_TIME.fullmatch(value) is None:
        return False
    datetime.fromisoformat(value.upper().replace("Z", "+00:00"))
    return True


def json_schema(schema):
    if not isinstance(schema, dict):
        return schema
    result = dict(schema)
    if "type" in schema and schema.get("nullable"):
        result["type"] = [schema["type"], "null"]
    if "properties" in schema:
        result["properties"] = {name: json_schema(value) for name, value in schema["properties"].items()}
        result.setdefault("additionalProperties", False)
    for key in ("items", "additionalProperties", "not"):
        if key in schema:
            result[key] = json_schema(schema[key])
    for key in ("allOf", "anyOf", "oneOf"):
        if key in schema:
            result[key] = [json_schema(subschema) for subschema in schema[key]]
    return result


def walk(value, path=()):
    if isinstance(value, dict):
        yield path, value
        for key, child in value.items():
            if key not in ("example", "examples"):
                yield from walk(child, (*path, key))
    if isinstance(value, list):
        for index, child in enumerate(value):
            yield from walk(child, (*path, str(index)))


def examples(document):
    for path, node in walk(document):
        schema = node.get("schema")
        if schema is None and not any(key in node for key in ("type", "$ref", "allOf", "anyOf", "oneOf")):
            continue
        schema = node if schema is None else schema
        if "example" in node:
            yield (*path, "example"), schema, node["example"]
        for name, example in node.get("examples", {}).items():
            if "$ref" in example:
                example = document["components"]["examples"][example["$ref"].removeprefix("#/components/examples/")]
            if "value" in example:
                yield (*path, "examples", name), schema, example["value"]


def main():
    document = yaml.safe_load(CONTRACT.read_text(encoding="utf-8"))
    models = {name: json_schema(schema) for name, schema in document["components"]["schemas"].items()}
    errors = []
    count = 0
    for path, schema, example in examples(document):
        validator = Draft4Validator(
            {"components": {"schemas": models}, "allOf": [json_schema(schema)]},
            format_checker=FORMATS,
        )
        for error in validator.iter_errors(example):
            location = "/".join((*path, *map(str, error.absolute_path)))
            errors.append(f"{location}: {error.message}")
        count += 1
    if errors:
        raise SystemExit("\n".join(errors))
    if not count:
        raise SystemExit("No OpenAPI examples found")
    print(f"Validated {count} OpenAPI examples.")


if __name__ == "__main__":
    main()
