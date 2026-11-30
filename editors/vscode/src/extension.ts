import {
	commands,
	type ExtensionContext,
	Range,
	type SemanticTokens,
	type SemanticTokensLegend,
	type TextEditor,
	ThemeColor,
	window,
	workspace,
} from "vscode";
import { LanguageClient, type Location, type Position, type ServerOptions, TransportKind } from "vscode-languageclient/node";
import { findJava, MINIMUM_JAVA } from "./java";
import { reactiveUses } from "./reactive";

let client: LanguageClient | undefined;

/** The command a code lens of the server runs to list the places that use a name. */
const SHOW_REFERENCES = "lithe.showReferences";

/** Starts the language server of `.lithe` files, a jar run by a JDK, which does all the work. */
export async function activate(context: ExtensionContext): Promise<void> {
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
	const server: ServerOptions = {
		command: java.command,
		args: ["-jar", settings.get<string>("server.jar") || context.asAbsolutePath("server/lithe-lsp.jar")],
		transport: TransportKind.stdio,
	};
	client = new LanguageClient("lithe", "Lithe", server, {
		documentSelector: [{ scheme: "file", language: "lithe" }],
		initializationOptions: { referencesCommand: SHOW_REFERENCES },
	});
	/** The list of references of VS Code takes its own types, which the server can't send. */
	context.subscriptions.push(
		commands.registerCommand(SHOW_REFERENCES, async (uri: string, position: Position, locations: Location[]) => {
			const converter = client!.protocol2CodeConverter;
			await commands.executeCommand(
				"editor.action.showReferences",
				converter.asUri(uri),
				converter.asPosition(position),
				await Promise.all(locations.map((location) => converter.asLocation(location))),
			);
		}),
	);
	await client.start();
	highlightReactiveUses(context);
}

export async function deactivate(): Promise<void> {
	await client?.stop();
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
