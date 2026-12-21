#![cfg_attr(not(target_os = "android"), allow(dead_code))]

use std::fmt::Write as _;
use std::sync::Once;

use tracing::field::{Field, Visit};
use tracing::span::{Attributes, Id, Record};
use tracing::{Event, Level, Metadata, Subscriber};

static TRACING_INIT: Once = Once::new();
const MAX_LOG_LINE_BYTES: usize = 512;

pub fn init() {
    TRACING_INIT.call_once(|| {
        let _ = tracing::subscriber::set_global_default(AndroidTracingSubscriber);
    });
}

pub(crate) fn should_log_event(level: &Level, target: &str) -> bool {
    if *level <= Level::WARN {
        return true;
    }
    if *level == Level::INFO {
        return target.starts_with("mirrlymasque")
            || target.starts_with("usque_transport")
            || target.starts_with("usque_core");
    }
    false
}

struct MessageVisitor {
    message: String,
    fields: String,
}

impl MessageVisitor {
    fn new() -> Self {
        Self {
            message: String::new(),
            fields: String::new(),
        }
    }

    fn format_line(self, target: &str) -> String {
        let mut out = if self.message.is_empty() {
            format!("[{target}] {}", self.fields.trim_start())
        } else if self.fields.is_empty() {
            format!("[{target}] {}", self.message)
        } else {
            format!("[{target}] {} ({})", self.message, self.fields.trim_start())
        };
        if out.len() > MAX_LOG_LINE_BYTES {
            let mut cutoff = MAX_LOG_LINE_BYTES;
            while cutoff > 0 && !out.is_char_boundary(cutoff) {
                cutoff -= 1;
            }
            out.truncate(cutoff);
            out.push_str("...");
        }
        out
    }
}

impl Visit for MessageVisitor {
    fn record_str(&mut self, field: &Field, value: &str) {
        if field.name() == "message" {
            self.message.push_str(value);
        } else {
            if !self.fields.is_empty() {
                self.fields.push(' ');
            }
            let _ = write!(self.fields, "{}={value}", field.name());
        }
    }

    fn record_debug(&mut self, field: &Field, value: &dyn std::fmt::Debug) {
        if field.name() == "message" {
            let _ = write!(self.message, "{value:?}");
        } else {
            if !self.fields.is_empty() {
                self.fields.push(' ');
            }
            let _ = write!(self.fields, "{}={value:?}", field.name());
        }
    }
}

struct AndroidTracingSubscriber;

impl Subscriber for AndroidTracingSubscriber {
    fn enabled(&self, metadata: &Metadata<'_>) -> bool {
        should_log_event(metadata.level(), metadata.target())
    }

    fn new_span(&self, _span: &Attributes<'_>) -> Id {
        Id::from_u64(1)
    }

    fn record(&self, _span: &Id, _values: &Record<'_>) {}

    fn record_follows_from(&self, _span: &Id, _follows: &Id) {}

    fn event(&self, event: &Event<'_>) {
        let meta = event.metadata();
        if !should_log_event(meta.level(), meta.target()) {
            return;
        }
        let mut visitor = MessageVisitor::new();
        event.record(&mut visitor);
        let _line = visitor.format_line(meta.target());

        #[cfg(target_os = "android")]
        {
            let prio = match *meta.level() {
                Level::ERROR => 6,
                Level::WARN => 5,
                _ => 4,
            };
            crate::android_log(prio, "MirrlyMasque", &_line);
        }
    }

    fn enter(&self, _span: &Id) {}

    fn exit(&self, _span: &Id) {}
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn filters_high_volume_debug_and_keeps_transport_warn_info() {
        assert!(should_log_event(&Level::ERROR, "quiche::recovery"));
        assert!(should_log_event(&Level::WARN, "usque_transport::h3"));
        assert!(should_log_event(&Level::INFO, "usque_transport::socks5"));
        assert!(!should_log_event(&Level::INFO, "h2::codec"));
        assert!(!should_log_event(&Level::DEBUG, "usque_transport::socks5"));
    }

    #[test]
    fn truncates_long_log_lines_cleanly() {
        let mut v = MessageVisitor::new();
        v.message = "a".repeat(700);
        let formatted = v.format_line("usque_transport");
        assert!(formatted.len() <= MAX_LOG_LINE_BYTES + 3);
        assert!(formatted.ends_with("..."));
    }
}
