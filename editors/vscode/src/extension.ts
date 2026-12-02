import { rename } from "node:fs/promises";
import {
	commands,
	type ExtensionContext,
	Hover,
	InlayHint,
	MarkdownString,
	type MarkedString,
	InlayHintKind,
	Location as VsLocation,
	type LocationLink,
	Position as VsPosition,
	ProgressLocation,
	Range,
	type SemanticTokens,
	type SemanticTokensLegend,
	type TextDocument,
	type TextEditor,
	ThemeColor,
	Uri,
	window,
	workspace,
} from "vscode";
import { type Hover as ProtocolHover, LanguageClient, type Location, type Position, type ServerOptions, TransportKind } from "vscode-languageclient/node";
import { findJava, MINIMUM_JAVA } from "./java";
import { BLOCK_VALUE, declaredType, INFERRED } from "./kotlin";
import { reactiveUses } from "./reactive";

let client: LanguageClient | undefined;

/** The command a code lens of the server runs to list the places that use a name. */
const SHOW_REFERENCES = "lithe.showReferences";

/** The command that stops the server and starts it again. */
const RESTART = "lithe.restartServer";

/**
 * The language of `package.json` that colors the Kotlin code blocks of a hover: the Kotlin grammar of the editor with what the grammar of Lithe adds. A
 * hover colors a block with its TextMate grammar only, so the semantic tokens that color the file don't reach it.
 */
const CODE_LANGUAGE = "lithe-script";

/** A part of a hover of the Kotlin language server, with its Kotlin code blocks in [CODE_LANGUAGE] like the ones of the Lithe server. */
function recolor(content: MarkdownString | MarkedString): MarkdownString | MarkedString {
	const kotlin = "```kotlin\n";
	if (typeof content === "string") return content.replaceAll(kotlin, `\`\`\`${CODE_LANGUAGE}\n`);
	if ("language" in content) return content.language === "kotlin" ? { language: CODE_LANGUAGE, value: content.value } : content;
	return Object.assign(new MarkdownString(content.value.replaceAll(kotlin, `\`\`\`${CODE_LANGUAGE}\n`)), {
		isTrusted: content.isTrusted,
		supportHtml: content.supportHtml,
		baseUri: content.baseUri,
	});
}

export async function activate(context: ExtensionContext): Promise<void> {
	context.subscriptions.push(
		/** The list of references of VS Code takes its own types, which the server can't send. */
		commands.registerCommand(SHOW_REFERENCES, async (uri: string, position: Position, locations: Location[]) => {
			const converter = client!.protocol2CodeConverter;
			await commands.executeCommand(
				"editor.action.showReferences",
				converter.asUri(uri),
				converter.asPosition(position),
				await Promise.all(locations.map((location) => converter.asLocation(location))),
			);
		}),
		commands.registerCommand(RESTART, () =>
			window.withProgress({ location: ProgressLocation.Notification, title: "Restarting the Lithe language server" }, () => restart(context)),
		),
	);
	await start(context);
	highlightReactiveUses(context);
}

export async function deactivate(): Promise<void> {
	await client?.stop();
}

/**
 * Starts the language server of `.lithe` files, a jar run by a JDK, which does all the work. The settings are read here, so a restart takes the ones that
 * changed. Without a JDK of the minimum version it says so and starts nothing.
 */
async function start(context: ExtensionContext): Promise<void> {
	const settings = workspace.getConfiguration("lithe");
	const java = await findJava(settings.get<string>("javaHome"), workspace.getConfiguration("java").get<string>("jdt.ls.java.home"));
	if (!java.command) {
		const open = "Open the setting";
		const choice = await window.showErrorMessage(
			`The Lithe language server needs a JDK ${MINIMUM_JAVA} or newer, and none was found. ${java.tried.join(" ")}`,
			open,
		);
		if (choice === open) await commands.executeCommand("workbench.action.openSettings", "lithe.javaHome");
		return;
	}
	const jar = settings.get<string>("server.jar") || context.asAbsolutePath("server/lithe-lsp.jar");
	/** A jar built while the server ran waits next to it as `.new`, since Windows keeps a jar in use in place. Nothing holds it open here, a restart included. */
	await rename(`${jar}.new`, jar).catch(() => undefined);
	const server: ServerOptions = { command: java.command, args: ["-jar", jar], transport: TransportKind.stdio };
	client = new LanguageClient("lithe", "Lithe", server, {
		documentSelector: [{ scheme: "file", language: "lithe" }],
		/**
		 * `componentTokens`: the `component` token type of the package.json, which colors tags like the classes of the theme. `codeLanguage` and
		 * `markupLanguage`: the languages the server writes the Kotlin and the markup code blocks of its hovers in.
		 */
		initializationOptions: { referencesCommand: SHOW_REFERENCES, componentTokens: true, codeLanguage: CODE_LANGUAGE, markupLanguage: "lithe" },
		/** What the Lithe server can't tell about Kotlin, the Kotlin language server of the editor tells, on the Kotlin the file compiles to. */
		middleware: {
			/**
			 * Both tell something: Lithe what the name is for the page, Kotlin its type and the declaration it resolves. Where Kotlin answers, the hover of
			 * Lithe leaves out its guesses about the standard library (`lithe/hover`), which Kotlin settles. The ranges Kotlin gives are the ones of its file.
			 */
			async provideHover(document, position, token, next) {
				const [own, kotlin] = await Promise.all([litheHover(document, position), askKotlin<Hover[]>("vscode.executeHoverProvider", document, position)]);
				if (!kotlin?.length) return next(document, position, token);
				return new Hover([...(own?.contents ?? []), ...kotlin.flatMap((hover) => hover.contents).map(recolor)], own?.range);
			},
			async provideDefinition(document, position, token, next) {
				const own = await next(document, position, token);
				if (own && (!Array.isArray(own) || own.length > 0)) return own;
				const kotlin = await askKotlin<(VsLocation | LocationLink)[]>("vscode.executeDefinitionProvider", document, position);
				return kotlin?.map((place) => ("targetUri" in place ? new VsLocation(place.targetUri, place.targetSelectionRange ?? place.targetRange) : place)) ?? own;
			},
			async provideInlayHints(document, range, token, next) {
				const own = (await next(document, range, token)) ?? [];
				return [...own, ...(await inferredTypes(document, range, own))];
			},
		},
	});
	await client.start();
}

/** What the provider [command] of the editor gives at the place of the Kotlin of [document] at [position], undefined where the file holds no such Kotlin. */
async function askKotlin<T>(command: string, document: TextDocument, position: VsPosition): Promise<T | undefined> {
	const current = client;
	if (!current) return undefined;
	const target = await current.sendRequest<KotlinPosition | null>("lithe/kotlinPosition", {
		textDocument: { uri: document.uri.toString() },
		position: current.code2ProtocolConverter.asPosition(position),
	});
	if (!target) return undefined;
	return commands.executeCommand<T>(command, Uri.parse(target.uri), new VsPosition(target.position.line, target.position.character));
}

/** The hover of the Lithe server for an editor that has the Kotlin of the place from elsewhere, see `lithe/hover` of the server. */
async function litheHover(document: TextDocument, position: VsPosition): Promise<Hover | undefined> {
	const current = client;
	if (!current) return undefined;
	const hover = await current.sendRequest<ProtocolHover | null>("lithe/hover", {
		textDocument: { uri: document.uri.toString() },
		position: current.code2ProtocolConverter.asPosition(position),
		kotlin: true,
	});
	return hover ? current.protocol2CodeConverter.asHover(hover) : undefined;
}

/** Where the Kotlin of a place of a `.lithe` file is, see `lithe/kotlinPosition` of the server. */
interface KotlinPosition {
	uri: string;
	position: { line: number; character: number };
}

/**
 * The types of the `derived` and `state` declarations and of the values `@if`, `@when` and `@await` declare in [range] that the Lithe server gave no hint
 * for, from the hover of the Kotlin language server: it infers them, which Lithe doesn't.
 */
async function inferredTypes(document: TextDocument, range: Range, own: InlayHint[]): Promise<InlayHint[]> {
	const start = document.offsetAt(range.start);
	const text = document.getText(range);
	const hinted = new Set(own.map((hint) => document.offsetAt(hint.position)));
	const hints = await Promise.all([...text.matchAll(INFERRED), ...text.matchAll(BLOCK_VALUE)].map(async (match) => {
		const name = match[1]!;
		const end = start + match.indices![1]![1];
		if (hinted.has(end)) return undefined;
		const hovers = await askKotlin<Hover[]>("vscode.executeHoverProvider", document, document.positionAt(end - 1));
		const markdown = hovers?.flatMap((hover) => hover.contents).map((content) => (typeof content === "string" ? content : content.value)).join("\n");
		const type = markdown && declaredType(markdown, name);
		return type ? new InlayHint(document.positionAt(end), `: ${type}`, InlayHintKind.Type) : undefined;
	}));
	return hints.filter((hint): hint is InlayHint => hint !== undefined);
}

/** Disposes the client, which stops a server that runs and also one that failed to start, then starts a new one. */
async function restart(context: ExtensionContext): Promise<void> {
	const old = client;
	client = undefined;
	await old?.dispose().catch(() => undefined);
	await start(context);
}

/** Paints a background behind the uses of what the page follows, which a color theme can't do from the semantic tokens alone. */
function highlightReactiveUses(context: ExtensionContext): void {
	const background = window.createTextEditorDecorationType({ backgroundColor: new ThemeColor("lithe.reactiveBackground") });

	async function paint(editor: TextEditor): Promise<void> {
		const { document } = editor;
		if (document.languageId !== "lithe") return;
		const { version } = document;
		const [legend, tokens] = await Promise.all([
			commands.executeCommand<SemanticTokensLegend | undefined>("vscode.provideDocumentSemanticTokensLegend", document.uri),
			commands.executeCommand<SemanticTokens | undefined>("vscode.provideDocumentSemanticTokens", document.uri),
		]);
		/** A newer text paints itself. */
		if (!legend || !tokens || document.version !== version) return;
		const uses = reactiveUses(legend.tokenModifiers, tokens.data);
		editor.setDecorations(background, uses.map(([line, start, length]) => new Range(line, start, line, start + length)));
	}

	const paintAll = () => window.visibleTextEditors.forEach(paint);
	context.subscriptions.push(
		background,
		window.onDidChangeVisibleTextEditors(paintAll),
		workspace.onDidChangeTextDocument(({ document }) => window.visibleTextEditors.filter((editor) => editor.document === document).forEach(paint)),
		/** What another file declares can start or stop being followed. */
		workspace.onDidSaveTextDocument(paintAll),
	);
	paintAll();
}
