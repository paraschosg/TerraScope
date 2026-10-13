package com.terrascope.ui.processes;

import com.terrascope.model.process.ProcessInfo;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** The rows of the process table: one per process, or one per program when grouped. Pure. */
final class ProcessRows {

    /**
     * One table row.
     *
     * @param key     a process key, or "program:" + the executable for a group
     * @param count   processes in the row (1 for a single process)
     * @param members the processes, by pid
     */
    record Row(String key, String name, String exe, long pid, int count, double cpu, long memory, long io, double gpu,
               int connections, int listening, int threads, int handles, String user, List<ProcessInfo> members) {

        boolean group() {
            return count > 1;
        }

        ProcessInfo first() {
            return members.getFirst();
        }
    }

    private ProcessRows() {
    }

    static List<Row> rows(List<ProcessInfo> processes, boolean group, String query) {
        String q = query == null ? "" : query.strip().toLowerCase(Locale.ROOT);
        List<ProcessInfo> matching = processes.stream().filter(p -> matches(p, q)).toList();
        if (!group) {
            return matching.stream().map(p -> single(p)).toList();
        }
        Map<String, List<ProcessInfo>> programs = new LinkedHashMap<>();
        for (ProcessInfo p : matching) {
            String program = (p.path().isEmpty() ? p.name() : p.path()).toLowerCase(Locale.ROOT);
            programs.computeIfAbsent(program, k -> new ArrayList<>()).add(p);
        }
        List<Row> rows = new ArrayList<>();
        for (Map.Entry<String, List<ProcessInfo>> entry : programs.entrySet()) {
            List<ProcessInfo> members = entry.getValue();
            if (members.size() == 1) {
                rows.add(single(members.getFirst()));
                continue;
            }
            ProcessInfo first = members.getFirst();
            String user = members.stream().map(ProcessInfo::user).distinct().count() == 1 ? first.user() : "Several users";
            rows.add(new Row("program:" + entry.getKey(), first.displayName(), first.name(), first.pid(), members.size(),
                    Math.min(1, members.stream().mapToDouble(ProcessInfo::cpu).sum()),
                    members.stream().mapToLong(ProcessInfo::memoryBytes).sum(),
                    members.stream().mapToLong(ProcessInfo::ioPerSecond).sum(),
                    members.stream().mapToDouble(ProcessInfo::gpu).max().orElse(-1),
                    members.stream().mapToInt(ProcessInfo::connections).sum(),
                    members.stream().mapToInt(ProcessInfo::listening).sum(),
                    members.stream().mapToInt(ProcessInfo::threads).sum(),
                    members.stream().mapToInt(ProcessInfo::handles).sum(), user, List.copyOf(members)));
        }
        return rows;
    }

    static Row single(ProcessInfo p) {
        return new Row(p.key(), p.displayName(), p.name(), p.pid(), 1, p.cpu(), p.memoryBytes(), p.ioPerSecond(), p.gpu(),
                p.connections(), p.listening(), p.threads(), p.handles(), p.user(), List.of(p));
    }

    static boolean matches(ProcessInfo p, String query) {
        if (query.isEmpty()) {
            return true;
        }
        return p.name().toLowerCase(Locale.ROOT).contains(query)
                || p.description().toLowerCase(Locale.ROOT).contains(query)
                || p.path().toLowerCase(Locale.ROOT).contains(query)
                || p.user().toLowerCase(Locale.ROOT).contains(query)
                || Long.toString(p.pid()).equals(query);
    }
}
