//go:build !android

package main

import "github.com/rs/zerolog"

func newLogger() zerolog.Logger {
	return zerolog.Nop()
}
