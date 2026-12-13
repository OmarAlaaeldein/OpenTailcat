package main

import (
	"errors"
	"flag"
	"fmt"
	"io"
	"os"
	"os/signal"
	"strings"
	"syscall"
	"time"

	"com.tailcat.vpn/engine"
)

const tokenEnvVar = "OTC_TOKEN"

func readToken(args []string, getenv func(string) string, stdin io.Reader) (string, error) {
	if len(args) > 0 {
		return "", fmt.Errorf("passing a token as a command-line argument is disabled (visible in ps/history); set %s or pipe it on stdin", tokenEnvVar)
	}
	if tok := getenv(tokenEnvVar); tok != "" {
		return tok, nil
	}
	if stdin == nil {
		return "", fmt.Errorf("connection token required: set %s or pipe it on stdin", tokenEnvVar)
	}
	raw, err := io.ReadAll(io.LimitReader(stdin, engine.MaxTokenStringLength+1))
	if err != nil {
		return "", fmt.Errorf("read token from stdin: %w", err)
	}
	tok := strings.TrimRight(string(raw), "\r\n")
	if tok == "" {
		return "", fmt.Errorf("connection token required: set %s or pipe it on stdin", tokenEnvVar)
	}
	return tok, nil
}

func main() {
	if len(os.Args) < 2 {
		printUsage()
		os.Exit(1)
	}

	command := os.Args[1]

	switch command {
	case "up", "connect":
		upCmd := flag.NewFlagSet("up", flag.ExitOnError)
		_ = upCmd.Parse(os.Args[2:])

		var stdin io.Reader = os.Stdin
		if info, err := os.Stdin.Stat(); err == nil && info.Mode()&os.ModeCharDevice != 0 {
			// Avoid blocking silently on an interactive TTY when OTC_TOKEN is unset.
			stdin = nil
		}
		token, err := readToken(upCmd.Args(), os.Getenv, stdin)
		if err != nil {
			fmt.Fprintf(os.Stderr, "Error: %v\n", err)
			os.Exit(1)
		}

		fmt.Println("Tailcat: preparing gateway handshake (no TUN interface is attached by this CLI)...")

		if err := engine.Prepare(token); err != nil {
			fmt.Fprintf(os.Stderr, "Failed to prepare gateway handshake: %v\n", err)
			os.Exit(1)
		}

		fmt.Println("Gateway handshake prepared (no TUN attached). Press Ctrl+C to stop.")

		sigChan := make(chan os.Signal, 1)
		signal.Notify(sigChan, os.Interrupt, syscall.SIGTERM)

		ticker := time.NewTicker(2 * time.Second)
		defer ticker.Stop()

		for {
			select {
			case <-sigChan:
				fmt.Println("\nStopping prepared gateway session...")
				_ = engine.Stop()
				fmt.Println("Stopped.")
				return
			case <-ticker.C:
				// Keep the prepared session open until interrupted.
			}
		}

	case "status":
		fmt.Fprintln(os.Stderr, "Note: tailcat-cli runs in-process with no background daemon; this shows only the current process state.")
		fmt.Println(engine.GetStatsJSON())

	case "down", "disconnect":
		fmt.Fprintln(os.Stderr, "Note: tailcat-cli runs in-process with no background daemon; stop an active 'up' process with Ctrl+C or SIGTERM.")
		if err := engine.Stop(); err != nil && !errors.Is(err, os.ErrClosed) {
			fmt.Fprintf(os.Stderr, "Stop error: %v\n", err)
			os.Exit(1)
		}

	default:
		printUsage()
		os.Exit(1)
	}
}

func printUsage() {
	fmt.Println("Tailcat Engine CLI (handshake probe only; no TUN or background daemon)")
	fmt.Println("\nUsage:")
	fmt.Printf("  %s=tc... tailcat-cli up     Prepare a gateway handshake until Ctrl+C\n", tokenEnvVar)
	fmt.Println("  tailcat-cli up < token.txt    Read token from stdin and prepare handshake")
	fmt.Println("  tailcat-cli status            Print in-process engine stats JSON (no daemon)")
	fmt.Println("  tailcat-cli down              In-process stop notice (use Ctrl+C on 'up')")
}
