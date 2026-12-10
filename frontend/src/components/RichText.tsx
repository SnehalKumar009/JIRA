import { Button, Group, Paper, Typography } from "@mantine/core";
import { EditorContent, useEditor, type JSONContent } from "@tiptap/react";
import StarterKit from "@tiptap/starter-kit";
import { useEffect } from "react";
import { cspNonce } from "../csp";

// Must match the server's allow-list (backend: platform/RichText.java).
const extensions = [
  StarterKit.configure({
    heading: { levels: [1, 2, 3] },
    link: { openOnClick: false, protocols: ["http", "https", "mailto"], autolink: true },
  }),
];

export type Doc = JSONContent;

export const isEmptyDoc = (doc: Doc | null | undefined) =>
  !doc || !doc.content || doc.content.every((node) => !node.content || node.content.length === 0);

/** Rich-text editor. Produces ProseMirror JSON (never HTML), validated again on the server. */
export function RichTextEditor({
  value,
  onChange,
  placeholder,
  minHeight = 100,
}: {
  value: Doc | null;
  onChange: (doc: Doc) => void;
  placeholder?: string;
  minHeight?: number;
}) {
  const editor = useEditor({
    extensions,
    content: value ?? undefined,
    injectNonce: cspNonce,
    onUpdate: ({ editor }) => onChange(editor.getJSON()),
  });

  if (!editor) {
    return null;
  }
  const mark = (label: string, active: boolean, run: () => void, title: string) => (
    <Button size="compact-xs" variant={active ? "filled" : "subtle"} onClick={run} title={title}>
      {label}
    </Button>
  );
  const chain = () => editor.chain().focus();

  return (
    <Paper withBorder p="xs">
      <Group gap={4} mb="xs">
        {mark("B", editor.isActive("bold"), () => chain().toggleBold().run(), "Bold")}
        {mark("I", editor.isActive("italic"), () => chain().toggleItalic().run(), "Italic")}
        {mark("S", editor.isActive("strike"), () => chain().toggleStrike().run(), "Strikethrough")}
        {mark("</>", editor.isActive("code"), () => chain().toggleCode().run(), "Code")}
        {mark("H2", editor.isActive("heading", { level: 2 }), () => chain().toggleHeading({ level: 2 }).run(), "Heading")}
        {mark("•", editor.isActive("bulletList"), () => chain().toggleBulletList().run(), "Bulleted list")}
        {mark("1.", editor.isActive("orderedList"), () => chain().toggleOrderedList().run(), "Numbered list")}
        {mark("❝", editor.isActive("blockquote"), () => chain().toggleBlockquote().run(), "Quote")}
        {mark("{ }", editor.isActive("codeBlock"), () => chain().toggleCodeBlock().run(), "Code block")}
        {mark("🔗", editor.isActive("link"), () => {
          const href = window.prompt("Link address (http, https or mailto)", editor.getAttributes("link").href ?? "https://");
          if (href === null) return;
          if (href === "") chain().unsetLink().run();
          else chain().extendMarkRange("link").setLink({ href }).run();
        }, "Link")}
      </Group>
      <Typography>
        <EditorContent editor={editor} style={{ minHeight }} aria-placeholder={placeholder} />
      </Typography>
    </Paper>
  );
}

/** Read-only rendering of a stored document. */
export function RichTextView({ value }: { value: Doc }) {
  const editor = useEditor({ extensions, content: value, editable: false, injectNonce: cspNonce });
  useEffect(() => {
    editor?.commands.setContent(value);
  }, [editor, value]);
  return (
    <Typography>
      <EditorContent editor={editor} />
    </Typography>
  );
}

export const textDoc = (text: string): Doc => ({
  type: "doc",
  content: [{ type: "paragraph", content: text ? [{ type: "text", text }] : [] }],
});
