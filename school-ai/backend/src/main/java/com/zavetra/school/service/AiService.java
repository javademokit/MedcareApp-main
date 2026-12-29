package com.zavetra.school.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zavetra.school.model.Student;
import com.zavetra.school.repo.Repos.StudentRepository;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

/** AI helpers. They use OpenAI when a key is set and fall back to built-in templates, so the app works without a key. */
@Service
public class AiService {
    private final String apiKey;
    private final String model;
    private final RestClient http;
    private final ObjectMapper mapper = new ObjectMapper();
    private final StudentRepository students;
    private final DashboardService dashboard;

    public AiService(@Value("${app.ai.openai-key:}") String apiKey, @Value("${app.ai.model:gpt-4o-mini}") String model,
                     RestClient.Builder builder, StudentRepository students, DashboardService dashboard) {
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.model = model;
        this.http = builder.baseUrl("https://api.openai.com").build();
        this.students = students;
        this.dashboard = dashboard;
    }

    public boolean aiEnabled() {
        return !apiKey.isBlank();
    }

    private String chat(String system, String user, boolean json) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("messages", List.of(Map.of("role", "system", "content", system), Map.of("role", "user", "content", user)));
        if (json) body.put("response_format", Map.of("type", "json_object"));
        String reply = http.post().uri("/v1/chat/completions")
                .header("Authorization", "Bearer " + apiKey)
                .contentType(MediaType.APPLICATION_JSON).body(body).retrieve().body(String.class);
        try {
            JsonNode root = mapper.readTree(reply);
            return root.path("choices").path(0).path("message").path("content").asText();
        } catch (Exception e) {
            throw new IllegalStateException("Could not read the AI reply.");
        }
    }

    public Map<String, Object> workflow(String prompt) {
        String text = prompt == null ? "" : prompt.trim();
        Map<String, Object> out = new LinkedHashMap<>();
        if (aiEnabled() && !text.isEmpty()) {
            try {
                String content = chat("You design school office workflows for an Indian school. Reply as JSON: "
                        + "{\"title\": string, \"steps\": [{\"step\": string, \"owner\": string, \"when\": string}]} with 5 to 8 short steps.", text, true);
                JsonNode n = mapper.readTree(content);
                out.put("source", "ai");
                out.put("title", n.path("title").asText(text));
                out.put("steps", mapper.convertValue(n.path("steps"), List.class));
                return out;
            } catch (Exception e) {
                out.put("note", "The AI service could not be reached, so a template was used.");
            }
        }
        out.put("source", "template");
        out.put("title", text.isEmpty() ? "School workflow" : text);
        out.put("steps", templateSteps(text));
        return out;
    }

    private static List<Map<String, String>> templateSteps(String text) {
        String t = text.toLowerCase();
        List<String[]> s = new ArrayList<>();
        if (t.contains("admission")) {
            s.add(new String[]{"Share the enquiry form and fee details with the family", "Office", "Day 1"});
            s.add(new String[]{"Collect the application and documents", "Office", "Day 1 to 3"});
            s.add(new String[]{"Hold the interaction or entrance test", "Teacher", "Day 4 to 7"});
            s.add(new String[]{"Principal approves and allots class and section", "Principal", "Day 8"});
            s.add(new String[]{"Collect admission fee and issue receipt", "Accounts", "Day 9"});
            s.add(new String[]{"Create the student record and message the parent", "Office", "Day 10"});
        } else if (t.contains("fee")) {
            s.add(new String[]{"Generate fee dues for the term", "Accounts", "Start of term"});
            s.add(new String[]{"Send the first reminder to parents", "Office", "7 days before due date"});
            s.add(new String[]{"Record payments and issue receipts", "Accounts", "Daily"});
            s.add(new String[]{"Send a second reminder for unpaid dues", "Office", "On due date"});
            s.add(new String[]{"Call families with dues over 30 days", "Principal", "Weekly"});
        } else if (t.contains("exam") || t.contains("result") || t.contains("report")) {
            s.add(new String[]{"Publish the exam schedule", "Exam cell", "4 weeks before"});
            s.add(new String[]{"Collect marks from subject teachers", "Teachers", "Within 5 days of exam"});
            s.add(new String[]{"Check marks and fix errors", "Class teacher", "Day 6"});
            s.add(new String[]{"Draft report-card remarks and edit them", "Class teacher", "Day 7"});
            s.add(new String[]{"Principal approves and results are shared with parents", "Principal", "Day 8"});
        } else if (t.contains("attendance") || t.contains("absent")) {
            s.add(new String[]{"Mark attendance for each class", "Class teacher", "First period"});
            s.add(new String[]{"Send absence messages to parents", "Office", "By 10 am"});
            s.add(new String[]{"Follow up on students absent 3 days in a row", "Class teacher", "Day 3"});
            s.add(new String[]{"Review low-attendance students with the principal", "Principal", "Weekly"});
        } else {
            s.add(new String[]{"Write down the goal and who is affected", "Principal", "Day 1"});
            s.add(new String[]{"List the tasks and assign an owner to each", "Office", "Day 1"});
            s.add(new String[]{"Set dates and reminders", "Office", "Day 2"});
            s.add(new String[]{"Carry out the tasks and record progress", "Owners", "Ongoing"});
            s.add(new String[]{"Review the result and change the process", "Principal", "End of month"});
        }
        List<Map<String, String>> out = new ArrayList<>();
        for (String[] a : s) {
            Map<String, String> m = new LinkedHashMap<>();
            m.put("step", a[0]);
            m.put("owner", a[1]);
            m.put("when", a[2]);
            out.add(m);
        }
        return out;
    }

    public Map<String, Object> remark(String studentId) {
        Student s = students.findById(studentId).orElseThrow(() -> new IllegalArgumentException("Student not found."));
        int[] a = dashboard.attendanceByStudent(90).get(studentId);
        double[] m = dashboard.marksByStudent().get(studentId);
        double att = a == null || a[1] == 0 ? -1 : a[0] * 100.0 / a[1];
        double mk = m == null || m[1] == 0 ? -1 : m[0] / m[1];
        String facts = s.name + ", class " + s.className + " " + s.section + ". Attendance: " + (att < 0 ? "not recorded" : Math.round(att) + "%")
                + ". Average marks: " + (mk < 0 ? "not recorded" : Math.round(mk) + "%") + ".";
        return write(s.name, facts, mk, att);
    }

    /** Remark for one semester's marksheet, from that semester's marks and attendance only. */
    public Map<String, Object> semesterRemark(String name, String className, double percent, double attendance, String extra) {
        String facts = name + ", class " + className.trim() + ". Semester marks: " + Math.round(percent) + "%. Attendance: "
                + (attendance < 0 ? "not recorded" : Math.round(attendance) + "%") + ". " + extra;
        return write(name, facts, percent, attendance);
    }

    private Map<String, Object> write(String name, String facts, double mk, double att) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("student", name);
        out.put("facts", facts);
        if (aiEnabled()) {
            try {
                out.put("remark", chat("You write a short, kind, honest report-card remark of 2 sentences for an Indian school teacher to edit. "
                        + "Use only the facts given.", facts, false).trim());
                out.put("source", "ai");
                return out;
            } catch (Exception e) {
                out.put("note", "The AI service could not be reached, so a template was used.");
            }
        }
        StringBuilder r = new StringBuilder(name.split(" ")[0]);
        if (mk >= 75) r.append(" has done very well this term");
        else if (mk >= 50) r.append(" has made steady progress this term");
        else if (mk >= 0) r.append(" needs extra support with studies this term");
        else r.append(" has no marks recorded yet");
        if (att >= 0 && att < 75) r.append(", and regular attendance will help a lot.");
        else if (att >= 90) r.append(", with excellent attendance.");
        else r.append(".");
        out.put("remark", r.toString());
        out.put("source", "template");
        return out;
    }
}
