export function dismissOnExit(menu: HTMLDetailsElement) {
	const trigger = menu.querySelector("summary")!;
	function closeOutside(event: Event) {
		if (!menu.contains(event.target as Node)) menu.open = false;
	}
	document.addEventListener("focusin", closeOutside);
	document.addEventListener("pointerdown", closeOutside);
	document.addEventListener("keydown", event => {
		if (event.key !== "Escape" || !menu.open) return;
		event.preventDefault();
		if (menu.contains(document.activeElement)) trigger.focus();
		menu.open = false;
	}, true);
	return trigger;
}
