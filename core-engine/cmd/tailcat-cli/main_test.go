package main

import (
	"strings"
	"testing"
)

func TestReadTokenRejectsPositionalArgs(t *testing.T) {
	if _, err := readToken([]string{"tcFAKE"}, func(string) string { return "" }, nil); err == nil {
		t.Fatal("positional token argument must be rejected")
	}
}

func TestReadTokenFromEnvOrStdin(t *testing.T) {
	got, err := readToken(nil, func(k string) string {
		if k == tokenEnvVar {
			return "tcFROMENV"
		}
		return ""
	}, strings.NewReader("tcFROMSTDIN\n"))
	if err != nil || got != "tcFROMENV" {
		t.Fatalf("env token = %q, %v; want tcFROMENV", got, err)
	}

	got, err = readToken(nil, func(string) string { return "" }, strings.NewReader("tcFROMSTDIN\r\n"))
	if err != nil || got != "tcFROMSTDIN" {
		t.Fatalf("stdin token = %q, %v; want tcFROMSTDIN", got, err)
	}

	if _, err := readToken(nil, func(string) string { return "" }, strings.NewReader("\n")); err == nil {
		t.Fatal("empty stdin must return error")
	}
}
