import { hydrate } from "@solidjs/web";
import App from "./App.tsx";

hydrate(() => <App />, document.querySelector<HTMLElement>("#app")!);
