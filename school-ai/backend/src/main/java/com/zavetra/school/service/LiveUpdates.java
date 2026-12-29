package com.zavetra.school.service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** Tells open screens that something changed (server-sent events), so they can reload. It carries no student data. */
@Component
public class LiveUpdates {
    private final List<SseEmitter> clients = new CopyOnWriteArrayList<>();

    public SseEmitter subscribe() {
        SseEmitter e = new SseEmitter(30 * 60 * 1000L); // the browser reconnects by itself after this
        e.onCompletion(() -> clients.remove(e));
        e.onTimeout(e::complete);
        e.onError(x -> clients.remove(e));
        clients.add(e);
        send(e, "ready", Map.of());
        return e;
    }

    public void changed(String type, String year, int semester, String className, String section) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", type);
        m.put("year", year);
        m.put("semester", semester);
        m.put("className", className);
        m.put("section", section);
        for (SseEmitter e : clients) send(e, "change", m);
    }

    private void send(SseEmitter e, String name, Object data) {
        try {
            e.send(SseEmitter.event().name(name).data(data));
        } catch (Exception x) {
            clients.remove(e);
        }
    }
}
