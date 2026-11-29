package main

import (
	"fmt"
	"sort"
)

// shapeOf describes a decoded JSON value for the logs without its contents: object keys and
// array lengths, numbers and booleans as they are (positions, sizes), every string replaced
// by its length. It is how Messenfeur learns the format of what it does not read yet.
func shapeOf(value any, depth int) any {
	if depth > 8 {
		return "…"
	}
	switch v := value.(type) {
	case map[string]any:
		keys := make([]string, 0, len(v))
		for key := range v {
			keys = append(keys, key)
		}
		sort.Strings(keys)
		out := make(map[string]any, len(v))
		for _, key := range keys {
			out[key] = shapeOf(v[key], depth+1)
		}
		return out
	case []any:
		if len(v) == 0 {
			return []any{}
		}
		return []any{fmt.Sprintf("%d items", len(v)), shapeOf(v[0], depth+1)}
	case string:
		return fmt.Sprintf("string(%d)", len(v))
	default:
		return v
	}
}
