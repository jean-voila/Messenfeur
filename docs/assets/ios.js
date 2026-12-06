// The same version metadata powers the guide and the AltStore catalog.
const source = document.currentScript.dataset.source;

fetch(source)
    .then((response) => response.ok ? response.json() : null)
    .then((catalog) => {
        const version = catalog?.apps.find((app) => app.bundleIdentifier === "fr.messenfeur")?.versions[0];
        if (!version) return;
        const download = new URL(version.downloadURL);
        if (download.origin !== "https://github.com" ||
            !download.pathname.startsWith("/jean-voila/Messenfeur/releases/download/ios-v") ||
            !download.pathname.endsWith(".ipa")) return;

        for (const link of document.querySelectorAll("[data-ipa]")) {
            link.href = download.href;
            link.textContent = link.dataset.label;
        }
        document.querySelector("[data-version]").textContent = version.version;
        document.querySelector("[data-version-row]").hidden = false;
    })
    .catch(() => {
        // The GitHub release links remain usable if the catalog is unavailable.
    });

const copy = document.querySelector("[data-copy]");
const sourceField = document.querySelector(".guide-source input");
if (navigator.clipboard?.writeText) {
    copy.hidden = false;
    copy.addEventListener("click", async () => {
        try {
            await navigator.clipboard.writeText(sourceField.value);
            document.querySelector(".guide-copy-status").textContent = copy.dataset.done;
        } catch {
            sourceField.focus();
            sourceField.select();
        }
    });
}
