package com.tradecore.server.risk;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

/** Operator commands typed into the server's terminal: open, close, status, help. */
public final class AdminConsole {

    private final MarketHours hours;
    private final PrintStream out;

    public AdminConsole(MarketHours hours, PrintStream out) {
        this.hours = hours;
        this.out = out;
    }

    /** Reads commands on a daemon thread until the input ends. */
    public void start(InputStream in) {
        Thread thread = new Thread(() -> {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    execute(line);
                }
            } catch (IOException e) {
                out.println("console stopped: " + e.getMessage());
            }
        }, "admin-console");
        thread.setDaemon(true);
        thread.start();
    }

    /** Runs one command; returns its reply. */
    public String execute(String line) {
        String reply = switch (line.strip().toLowerCase()) {
            case "open" -> {
                hours.open();
                yield "market is open";
            }
            case "close" -> {
                hours.close();
                yield "market is closed";
            }
            case "status" -> "market is " + (hours.isOpen() ? "open" : "closed");
            case "" -> "";
            default -> "commands: open, close, status";
        };
        if (!reply.isEmpty()) {
            out.println(reply);
        }
        return reply;
    }
}
