(() => {
    "use strict";

    const script = document.currentScript;
    if (!script) {
        return;
    }

    const publicId = script.getAttribute("data-widget-id");
    const idPattern = /^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i;
    const createInstanceId = () => {
        try {
            if (globalThis.crypto && typeof globalThis.crypto.randomUUID === "function") {
                return globalThis.crypto.randomUUID();
            }
        } catch {
            // Use the fallback when the browser blocks randomUUID.
        }

        try {
            if (globalThis.crypto && typeof globalThis.crypto.getRandomValues === "function") {
                const bytes = new Uint8Array(16);
                globalThis.crypto.getRandomValues(bytes);
                return Array.from(bytes, (byte) => byte.toString(16).padStart(2, "0")).join("");
            }
        } catch {
            // Use the fallback when secure random values are unavailable.
        }

        return `${Date.now().toString(36)}-${Math.random().toString(36).slice(2)}-${Math.random().toString(36).slice(2)}`;
    };
    const instanceId = createInstanceId();
    const host = script.parentElement || document.body;
    const root = document.createElement("section");
    root.setAttribute("aria-live", "polite");
    root.className = "embedded-contact-widget";
    host.appendChild(root);

    const showMessage = (message) => {
        root.replaceChildren();
        const status = document.createElement("p");
        status.setAttribute("role", "status");
        status.textContent = message;
        root.appendChild(status);
    };

    const safeText = (value, maxLength) =>
        typeof value === "string"
        && value.trim().length > 0
        && value.length <= maxLength
        && !/[<>\u0000-\u001f\u007f]/.test(value);

    const validConfiguration = (configuration) => {
        if (!configuration
            || !safeText(configuration.title, 100)
            || !safeText(configuration.description, 500)
            || !safeText(configuration.submitButtonLabel, 60)
            || !configuration.theme
            || !["primaryColor", "backgroundColor", "textColor"].every((key) =>
                typeof configuration.theme[key] === "string"
                && /^#[0-9a-fA-F]{6}$/.test(configuration.theme[key]))
            || !Array.isArray(configuration.fields)
            || configuration.fields.length < 1
            || configuration.fields.length > 30) {
            return false;
        }

        const names = new Set();
        return configuration.fields.every((field) => {
            if (!field
                || !safeText(field.name, 50)
                || !/^[A-Za-z][A-Za-z0-9_]{0,49}$/.test(field.name)
                || names.has(field.name)
                || !safeText(field.label, 100)
                || !["text", "email", "tel", "textarea", "select"].includes(field.type)
                || typeof field.required !== "boolean"
                || (field.placeholder != null && !safeText(field.placeholder, 200))) {
                return false;
            }
            names.add(field.name);
            if (field.type === "select") {
                return Array.isArray(field.options)
                    && field.options.length > 0
                    && field.options.length <= 50
                    && field.options.every((option) => safeText(option, 100));
            }
            return field.options == null || field.options.length === 0;
        });
    };

    const createField = (field) => {
        const wrapper = document.createElement("div");
        const label = document.createElement("label");
        const controlId = `embedded-widget-${instanceId}-${field.name}`;
        label.setAttribute("for", controlId);
        label.textContent = field.label;

        let control;
        if (field.type === "textarea") {
            control = document.createElement("textarea");
        } else if (field.type === "select") {
            control = document.createElement("select");
            field.options.forEach((optionText) => {
                const option = document.createElement("option");
                option.value = optionText;
                option.textContent = optionText;
                control.appendChild(option);
            });
        } else {
            control = document.createElement("input");
            control.type = field.type;
        }

        control.id = controlId;
        control.name = field.name;
        control.required = field.required;
        if (field.placeholder && control.tagName !== "SELECT") {
            control.placeholder = field.placeholder;
        }
        wrapper.append(label, control);
        return wrapper;
    };

    const render = (configuration) => {
        root.replaceChildren();
        root.style.color = configuration.theme.textColor;
        root.style.backgroundColor = configuration.theme.backgroundColor;
        root.style.border = `1px solid ${configuration.theme.primaryColor}`;
        root.style.padding = "1rem";

        const title = document.createElement("h2");
        title.textContent = configuration.title;
        const description = document.createElement("p");
        description.textContent = configuration.description;
        const form = document.createElement("form");
        configuration.fields.forEach((field) => form.appendChild(createField(field)));

        const submit = document.createElement("button");
        submit.type = "submit";
        submit.textContent = configuration.submitButtonLabel;
        submit.style.backgroundColor = configuration.theme.primaryColor;
        submit.style.color = configuration.theme.backgroundColor;
        form.appendChild(submit);
        form.addEventListener("submit", (event) => {
            event.preventDefault();
            showMessage("Form submission is not available yet.");
        });

        root.append(title, description, form);
    };

    if (!publicId || !idPattern.test(publicId)) {
        showMessage("This widget is missing a valid widget ID.");
        return;
    }

    let apiOrigin;
    try {
        apiOrigin = new URL(script.src, document.baseURI).origin;
    } catch {
        showMessage("This widget could not load its configuration.");
        return;
    }

    showMessage("Loading widget…");
    fetch(`${apiOrigin}/public/v1/widgets/${encodeURIComponent(publicId)}/config`, {
        method: "GET",
        mode: "cors",
        credentials: "omit",
        headers: {Accept: "application/json"}
    })
        .then((response) => {
            if (!response.ok) {
                throw new Error("Widget configuration is unavailable.");
            }
            return response.json();
        })
        .then((configuration) => {
            if (!validConfiguration(configuration)) {
                throw new Error("Widget configuration is invalid.");
            }
            render(configuration);
        })
        .catch(() => showMessage("This widget could not be loaded."));
})();
