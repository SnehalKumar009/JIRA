// The per-request CSP nonce the server writes into index.html (ADR-0021). Libraries that create
// <style> elements (Mantine, Tiptap) must stamp it on them.
export const cspNonce = document.querySelector<HTMLMetaElement>('meta[name="csp-nonce"]')?.content ?? "";
