package com.kacperports.chargectl;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** One persistent root shell (su). Commands run one at a time; stderr is merged into stdout. */
final class RootShell {

    static final class Result {
        final int code;
        final String out;

        Result(int code, String out) {
            this.code = code;
            this.out = out;
        }
    }

    private static final RootShell INSTANCE = new RootShell();
    private static final String EOF_LINE = "\u0000EOF";

    static RootShell get() {
        return INSTANCE;
    }

    private Process proc;
    private BufferedWriter in;
    private LinkedBlockingQueue<String> queue;

    private void open() throws IOException {
        proc = new ProcessBuilder("su").redirectErrorStream(true).start();
        in = new BufferedWriter(new OutputStreamWriter(proc.getOutputStream()));
        final LinkedBlockingQueue<String> q = new LinkedBlockingQueue<>();
        queue = q;
        final BufferedReader reader = new BufferedReader(new InputStreamReader(proc.getInputStream()));
        Thread t = new Thread(() -> {
            try {
                String line;
                while ((line = reader.readLine()) != null) q.add(line);
            } catch (IOException ignored) {
            }
            q.add(EOF_LINE);
        });
        t.setDaemon(true);
        t.start();
    }

    private void close() {
        try {
            if (proc != null) proc.destroy();
        } catch (Exception ignored) {
        }
        proc = null;
        in = null;
        queue = null;
    }

    synchronized Result run(String cmd, long timeoutMs) {
        try {
            if (proc == null) open();
            String marker = "__END_" + System.nanoTime() + "__";
            in.write(cmd);
            in.write("\n__c=$?; echo; echo " + marker + "$__c\n");
            in.flush();

            StringBuilder out = new StringBuilder();
            long deadline = System.currentTimeMillis() + timeoutMs;
            while (true) {
                long left = deadline - System.currentTimeMillis();
                String line = left > 0 ? queue.poll(left, TimeUnit.MILLISECONDS) : null;
                if (line == null || line.equals(EOF_LINE)) {
                    close();
                    return new Result(-1, out.toString());
                }
                int i = line.indexOf(marker);
                if (i >= 0) {
                    int code = 0;
                    try {
                        code = Integer.parseInt(line.substring(i + marker.length()).trim());
                    } catch (NumberFormatException ignored) {
                    }
                    String s = out.toString();
                    if (s.endsWith("\n")) s = s.substring(0, s.length() - 1); // guard newline from "echo"
                    return new Result(code, s);
                }
                out.append(line).append('\n');
            }
        } catch (Exception e) {
            close();
            return new Result(-1, String.valueOf(e));
        }
    }
}
