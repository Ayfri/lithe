import { hydrate } from "@solidjs/web";
import App from "./App.tsx";
import "./app.css";

hydrate(() => <App />, document.querySelector<HTMLElement>("#app")!);
