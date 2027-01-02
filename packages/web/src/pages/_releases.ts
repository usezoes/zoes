import ActiveSessions from "../components/ActiveSessions.astro";
import BoardChat from "../components/BoardChat.astro";
import CloudMachines from "../components/CloudMachines.astro";
import ExpandComposer from "../components/ExpandComposer.astro";
import PullRequests from "../components/PullRequests.astro";
import SendPullRequest from "../components/SendPullRequest.astro";
import SessionGroups from "../components/SessionGroups.astro";
import SidebarStyle from "../components/SidebarStyle.astro";
import TurnDetails from "../components/TurnDetails.astro";

export const releases = [
	{
		version: "0.1.112", date: "2027-01-02",
		title: "Send a pull request to an agent",
		summary: "Pick Send to agent on the Pull requests page to start a session with that pull request already linked, then say what you want done. The page now lists only pull requests from the projects in your sidebar, and you can resize the list. On iPhone, the app opens on New session, and dictation shows a live waveform.",
		Demo: SendPullRequest,
	},
	{
		version: "0.1.111", date: "2027-01-01",
		title: "Every pull request that needs you",
		summary: "The new Pull requests page lists the pull requests from your GitHub accounts, starting with the ones that need you. Read, review and merge them there, or send the fixes to an agent. You can also dictate prompts on desktop and iPhone with a language model that runs on your own device, no Claude or Codex login needed.",
		Demo: PullRequests,
	},
	{
		version: "0.1.110", date: "2026-12-30",
		title: "Manage your Board from a chat",
		summary: "Ask a chat to add a ticket, set its labels and priority, start it or complete every ticket in the project, and the Board updates to match. Idle chats can now sleep to free memory until your next message: pick a delay under Settings › General › Quitting & sleep. The desktop app also speaks Korean.",
		Demo: BoardChat,
	},
	{
		version: "0.1.109", date: "2026-12-29",
		title: "See only your active sessions",
		summary: "Pick Active only under Settings › Sidebar & Inbox › Show sessions to fold away sessions that have been quiet for a day or whose pull request merged. They stay one click away, and you can change how long a session waits before it folds. You can also pick a new app icon on desktop and iPhone.",
		Demo: ActiveSessions,
	},
	{
		version: "0.1.108", date: "2026-12-28",
		title: "Run sessions on cloud machines",
		summary: "Connect your Instabox account under Settings › Sandboxes, and new sessions can run on a cloud machine that keeps working while your computer sleeps. Zoes makes a Linux machine when you need one and deletes it with its last session, or you can create one with a GPU, macOS or Windows. This replaces Boat machines.",
		Demo: CloudMachines,
	},
	{
		version: "0.1.107", date: "2026-12-27",
		title: "More room for long prompts on iPhone",
		summary: "In the iOS app, prompts of two or more lines now use the full width of the text box. From four lines, tap the expand button to write in a taller box without leaving the chat. On desktop, sidebar rows show how long ago their sessions were last active.",
		Demo: ExpandComposer,
	},
	{
		version: "0.1.106", date: "2026-12-25",
		title: "A simpler chat on iPhone",
		summary: "The iOS app now shows each answer on its own. Tap View details to see what that turn changed and what the agent did. Links and HTML previews open in a browser inside the app, and after you pair with a Mac you can add the machines it’s connected to.",
		Demo: TurnDetails,
	},
	{
		version: "0.1.105", date: "2026-12-24",
		title: "A sidebar with a bottom bar",
		summary: "Pick Bottom bar under Settings › Sidebar & Inbox › Sidebar style to move the page buttons under the list. Projects with a working agent come first, and the rest follow by last activity. Agents on an SSH host can now use the browser beside their chat, and Antigravity takes several accounts.",
		Demo: SidebarStyle,
	},
	{
		version: "0.1.104", date: "2026-12-23",
		title: "A more flexible sidebar",
		summary: "Start a new session at the top of the sidebar. Group sessions by project or status, or keep them in one list. Zoes remembers your choice.",
		Demo: SessionGroups,
	},
	{
		version: "0.1.103", date: "2026-12-22",
		title: "Windows updates are back",
		summary: "We fixed a signing issue that kept Windows builds out of the last three releases.",
	},
	{
		version: "0.1.102", date: "2026-12-22",
		title: "Test on multiple devices in Simulator",
		summary: "Drop your app onto a device to install it, record a test on one screen and replay it on another. Pin a note directly on a screen to show your agent what to fix.",
	},
	{
		version: "0.1.101", date: "2026-12-19",
		title: "Dictate a prompt",
		summary: "Speak into the composer with Claude Code’s voice input. You can also preview HTML pages in a floating window without leaving the chat.",
	},
	{
		version: "0.1.100", date: "2026-12-18",
		title: "A browser beside your chat",
		summary: "Your agent can open a site and test it while you watch. Click into the page to take over at any time.",
	},
];
