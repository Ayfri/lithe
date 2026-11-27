import { join } from "node:path";
import { type ExtensionContext, workspace } from "vscode";
import { LanguageClient, type ServerOptions, TransportKind } from "vscode-languageclient/node";

let client: LanguageClient | undefined;

/** Starts the language server of `.lithe` files, a jar run by a JDK, which does all the work. */
export async function activate(context: ExtensionContext): Promise<void> {
	const settings = workspace.getConfiguration("lithe");
	const javaHome = settings.get<string>("javaHome") || process.env.JAVA_HOME;
	const server: ServerOptions = {
		command: javaHome ? join(javaHome, "bin", "java") : "java",
		args: ["-jar", settings.get<string>("server.jar") || context.asAbsolutePath("server/lithe-lsp.jar")],
		transport: TransportKind.stdio,
	};
	client = new LanguageClient("lithe", "Lithe", server, { documentSelector: [{ scheme: "file", language: "lithe" }] });
	await client.start();
}

export async function deactivate(): Promise<void> {
	await client?.stop();
}
