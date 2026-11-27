import { join } from "node:path";
import { commands, type ExtensionContext, workspace } from "vscode";
import { LanguageClient, type Location, type Position, type ServerOptions, TransportKind } from "vscode-languageclient/node";

let client: LanguageClient | undefined;

/** The command a code lens of the server runs to list the places that use a name. */
const SHOW_REFERENCES = "lithe.showReferences";

/** Starts the language server of `.lithe` files, a jar run by a JDK, which does all the work. */
export async function activate(context: ExtensionContext): Promise<void> {
	const settings = workspace.getConfiguration("lithe");
	const javaHome = settings.get<string>("javaHome") || process.env.JAVA_HOME;
	const server: ServerOptions = {
		command: javaHome ? join(javaHome, "bin", "java") : "java",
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
}

export async function deactivate(): Promise<void> {
	await client?.stop();
}
