export function neutralizeMentions(text) {
  return String(text ?? "")
    .replace(/@(everyone|here)\b/gi, "@\u200b$1")
    .replace(/<@/g, "<\u200b@")
    .replace(/\]\(/g, "]\u200b(");
}

export function cleanSingleLine(value, maxChars) {
  return String(value ?? "")
    .replace(/[\r\n\t]+/g, " ")
    .replace(/[\x00-\x1f\x7f]/g, "")
    .trim()
    .slice(0, maxChars);
}

export function detectReportFlags(reportText) {
  let text = String(reportText ?? "");
  // Exclude the user-authored report block so typing words like "app crashed:" cannot spoof flags.
  if (text.startsWith("=== User Report ===")) {
    const endIdx = text.indexOf("\n===================");
    if (endIdx !== -1) {
      text = text.slice(endIdx + "\n===================".length);
    }
  }
  const hasCrash =
    text.includes("Last recorded crash") ||
    text.includes("Uncaught exception") ||
    text.includes("app crashed:");
  const hasUsbIssues =
    text.includes("Recent USB events") ||
    text.includes("USB events from the previous runs") ||
    text.includes("USB feedback trace (last failure");
  return { hasCrash, hasUsbIssues };
}
