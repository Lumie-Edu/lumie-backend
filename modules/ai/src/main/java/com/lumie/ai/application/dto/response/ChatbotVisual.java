package com.lumie.ai.application.dto.response;

import java.util.List;

/** Display-only data derived from authorized chatbot evidence. */
public sealed interface ChatbotVisual permits ChatbotVisual.Metrics, ChatbotVisual.Table,
        ChatbotVisual.BarChart, ChatbotVisual.Progress {

    record Metric(String label, String value) {}

    record Point(String label, long value) {}

    enum Type { metrics, table, barChart, progress }

    record Metrics(Type type, String title, List<Metric> metrics) implements ChatbotVisual {
        public Metrics(String title, List<Metric> metrics) {
            this(Type.metrics, title, List.copyOf(metrics));
        }
    }

    record Table(Type type, String title, List<String> columns, List<List<String>> rows) implements ChatbotVisual {
        public Table(String title, List<String> columns, List<List<String>> rows) {
            this(Type.table, title, List.copyOf(columns), rows.stream().map(List::copyOf).toList());
        }
    }

    record BarChart(Type type, String title, String unit, List<Point> points) implements ChatbotVisual {
        public BarChart(String title, String unit, List<Point> points) {
            this(Type.barChart, title, unit, List.copyOf(points));
        }
    }
    record Progress(Type type, String title, String unit, long value, long total) implements ChatbotVisual {
        public Progress(String title, String unit, long value, long total) {
            this(Type.progress, title, unit, value, total);
        }
    }
}
