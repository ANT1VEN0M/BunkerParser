package main

import (
	"context"
	"errors"
	"flag"
	"fmt"
	"log"
	"net"
	"net/http"
	"os"
	"os/exec"
	"os/signal"
	"runtime"
	"syscall"
	"time"
)

func main() {
	listen := flag.String("listen", "127.0.0.1:8787", "адрес локального веб-интерфейса")
	noOpen := flag.Bool("no-open", false, "не открывать браузер автоматически")
	showVersion := flag.Bool("version", false, "показать версию")
	flag.Parse()

	if *showVersion {
		fmt.Printf("BunkerParser Desktop %s (%s/%s)\n", appVersion, runtime.GOOS, runtime.GOARCH)
		return
	}
	if _, _, err := net.SplitHostPort(*listen); err != nil {
		fmt.Fprintln(os.Stderr, "Некорректный -listen:", err)
		os.Exit(2)
	}

	srv := &http.Server{
		Addr:              *listen,
		Handler:           NewServer(),
		ReadHeaderTimeout: 10 * time.Second,
		ReadTimeout:       30 * time.Second,
		WriteTimeout:      30 * time.Second,
		IdleTimeout:       60 * time.Second,
	}

	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()

	ln, err := net.Listen("tcp", *listen)
	if err != nil {
		fmt.Fprintln(os.Stderr, "Не удалось запустить сервер:", err)
		os.Exit(1)
	}
	xray := findXray("")
	xrayStatus := "не найден (режим Xray отключён)"
	if xray != "" {
		xrayStatus = xray
	}
	url := "http://" + ln.Addr().String()
	fmt.Printf("BunkerParser Desktop %s\n", appVersion)
	fmt.Printf("UI:   %s\n", url)
	fmt.Printf("Xray: %s\n", xrayStatus)
	fmt.Println("Остановка: Ctrl+C")

	if !*noOpen {
		go func() {
			time.Sleep(300 * time.Millisecond)
			openBrowser(url)
		}()
	}
	go func() {
		<-ctx.Done()
		shutdownCtx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
		defer cancel()
		_ = srv.Shutdown(shutdownCtx)
	}()

	if err := srv.Serve(ln); err != nil && !errors.Is(err, http.ErrServerClosed) {
		log.Println("Ошибка сервера:", err)
		os.Exit(1)
	}
}

func openBrowser(url string) {
	var cmd *exec.Cmd
	switch runtime.GOOS {
	case "windows":
		cmd = exec.Command("rundll32", "url.dll,FileProtocolHandler", url)
	case "darwin":
		cmd = exec.Command("open", url)
	default:
		cmd = exec.Command("xdg-open", url)
	}
	_ = cmd.Start()
}
