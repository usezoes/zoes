import { Schema } from "effect";
import { PhoneAccess } from "./launch.js";
import { LocalId } from "./locals.js";
import { BotSkillProposal, PermissionRequest, TimelineItem } from "./timeline.js";

export const CAP_BOTS = "bots.v3";

const FollowUpState = Schema.Literal("open", "done", "dismissed");
const Tidiness = Schema.Literal("night", "week", "off");

/** A teammate with one lasting main chat. */
export const Bot = Schema.Struct({
  id: Schema.String,
  name: Schema.String,
  /** The path of the project it works on; absent for none. */
  project: Schema.optional(Schema.String),
  provider: Schema.String,
  model: Schema.optional(Schema.String),
  effort: Schema.optional(Schema.String),
  access: PhoneAccess,
  /** Its main chat; absent until that has started. */
  agentId: Schema.optional(Schema.String),
  /** What is written to a paused bot waits, and its automations are skipped. */
  paused: Schema.optional(Schema.Boolean),
  /** When its main chat, whose turn the account's usage limit ended, goes on by itself. */
  limitedUntil: Schema.optional(Schema.Number),
  /** Tell the user when one of its threads needs them, and when one is done. */
  notifyNeeds: Schema.optional(Schema.Boolean),
  notifyDone: Schema.optional(Schema.Boolean),
  /** The user's messages wait for the end of its turn; absent, they join the turn under way. */
  queue: Schema.optional(Schema.Boolean),
  /** How its mascot looks, by the clients' own names; absent is their default. */
  shape: Schema.optional(Schema.String),
  color: Schema.optional(Schema.String),
  /** When it tidies its memory. */
  tidy: Tidiness,
  /** It picks up what the user promises and waits for, and brings it up. */
  followUps: Schema.optional(Schema.Boolean),
  /** It looks around during the day for what needs the user, last at checkedAt. */
  checkIn: Schema.optional(Schema.Boolean),
  checkedAt: Schema.optional(Schema.Number),
});
export type Bot = typeof Bot.Type;

/** One thing a bot remembers. The id is its text's. */
export const MemoryLine = Schema.Struct({
  id: Schema.String,
  text: Schema.String,
  /** Who wrote it; absent when the file was edited by hand. */
  by: Schema.optional(Schema.Literal("user", "bot")),
  /** The session it was written in. */
  agentId: Schema.optional(Schema.String),
  at: Schema.optional(Schema.Number),
});
export type MemoryLine = typeof MemoryLine.Type;

/** One time a bot tidied its memory, which is undone whole. */
export const BotTidy = Schema.Struct({
  id: Schema.String,
  at: Schema.Number,
  changes: Schema.Array(
    Schema.Struct({
      kind: Schema.Literal("merged", "filed", "retired", "added"),
      text: Schema.String,
      /** The line it was merged into, or the note it was filed in. */
      into: Schema.optional(Schema.String),
    }),
  ),
  undone: Schema.optional(Schema.Boolean),
});
export type BotTidy = typeof BotTidy.Type;

/** Something a bot brings up when its time comes. */
export const FollowUp = Schema.Struct({
  id: Schema.String,
  kind: Schema.Literal("promise", "waiting", "goal", "reminder"),
  title: Schema.String,
  /** What the user said, in the message messageId; absent when the bot wrote the entry itself. */
  quote: Schema.optional(Schema.String),
  messageId: Schema.optional(Schema.String),
  /** With dueDay noon of the day it is due on, at no set time. */
  due: Schema.optional(Schema.Number),
  dueDay: Schema.optional(Schema.Boolean),
  state: FollowUpState,
  /** When one put off is brought up again. */
  until: Schema.optional(Schema.Number),
  /** When the bot brought it up. */
  told: Schema.optional(Schema.Number),
  at: Schema.Number,
  closedAt: Schema.optional(Schema.Number),
});
export type FollowUp = typeof FollowUp.Type;

/** One piece of a bot's work, with its own chat, session and worktree. */
export const BotThread = Schema.Struct({
  id: Schema.String,
  botId: Schema.String,
  /** The session that runs it; absent until that has started. */
  agentId: Schema.optional(Schema.String),
  /** As the bot's, for this session. */
  limitedUntil: Schema.optional(Schema.Number),
  /** Why it never started; it has no session then. */
  error: Schema.optional(Schema.String),
  /** Empty for the session's own. */
  title: Schema.String,
  /** The group it was started from; absent for the main chat. */
  groupId: Schema.optional(Schema.String),
  /** The chat that started it hasn't had its report: it is at work until then, whatever its session says between turns. */
  owed: Schema.optional(Schema.Boolean),
  done: Schema.optional(Schema.Boolean),
  createdAt: Schema.Number,
});
export type BotThread = typeof BotThread.Type;

/** How the user answered an ask. */
export const BotAnswer = Schema.Struct({
  decision: Schema.String,
  option: Schema.optional(Schema.String),
  message: Schema.optional(Schema.String),
  answers: Schema.optional(Schema.Record({ key: Schema.String, value: Schema.String })),
  at: Schema.optional(Schema.Number),
});
export type BotAnswer = typeof BotAnswer.Type;

/** An emoji on a message. pocketd takes any. */
export const BotEmoji = Schema.NonEmptyString.pipe(Schema.maxLength(64));

export const BotReaction = Schema.Struct({
  emoji: BotEmoji,
  /** `user`, or a bot's id. */
  by: Schema.String,
  at: Schema.Number,
  /** The bot was told of the user's. */
  heard: Schema.optional(Schema.Boolean),
});
export type BotReaction = typeof BotReaction.Type;

/** What a message was when it was answered: its start, and its first image. */
export const BotQuote = Schema.Struct({
  id: Schema.String,
  /** "user", or a bot's id. */
  by: Schema.String,
  text: Schema.optional(Schema.String),
  image: Schema.optional(Schema.String),
});
export type BotQuote = typeof BotQuote.Type;

/** One message of a bot's main chat or of a thread. One that comes again with the same id changed. */
export const BotMessage = Schema.Struct({
  id: Schema.String,
  seq: Schema.Number,
  /** The thread it was said in; absent in the main chat. */
  threadId: Schema.optional(Schema.String),
  /** A thread's message that the main chat shows too: its brief, on its card, its answers, asks and end. */
  main: Schema.optional(Schema.Boolean),
  /** `bot` is the agent of the chat it is in; `main` the main chat and `thread` another thread, writing in this one; `teammate` the bot `peerId`. */
  from: Schema.Literal("user", "bot", "main", "thread", "automation", "teammate"),
  /**
   * `threads` shows the threads a turn started, `passed` the `text` given on to one or to the bot `peerId`, `ended` one that
   * ended without an answer, `answer` what a teammate answered, and `waits` that it waits for the user, in its own chat.
   */
  kind: Schema.Literal("text", "threads", "passed", "ask", "ended", "answer", "waits", "made", "changed", "moved"),
  /** The automation's name, or what the bot `peerId` was called. */
  title: Schema.optional(Schema.String),
  text: Schema.optional(Schema.String),
  at: Schema.Number,
  /** The threads it is about. */
  threadIds: Schema.optional(Schema.Array(Schema.String)),
  /** The bot on the other side of a message between two, which may be gone. */
  peerId: Schema.optional(Schema.String),
  /** How many tool calls came before it; bots.steps.get returns them. */
  steps: Schema.optional(Schema.Number),
  /** A thread's answer the main chat was told of, or the bot's that `peerId` was. */
  told: Schema.optional(Schema.Boolean),
  /** A user's message the bot didn't get, for the reason in `error`. */
  unsent: Schema.optional(Schema.Boolean),
  /** A user's message that waits for the end of the bot's turn. */
  queued: Schema.optional(Schema.Boolean),
  error: Schema.optional(Schema.String),
  /** Open until `closed`; closed without an answer it went away. */
  ask: Schema.optional(PermissionRequest),
  /** A question the bot went on without an answer to, which still takes one until `closed`. */
  late: Schema.optional(Schema.Boolean),
  closed: Schema.optional(Schema.Boolean),
  answer: Schema.optional(BotAnswer),
  /** The bot that said it in a group, and the bots there it is for. */
  author: Schema.optional(Schema.String),
  to: Schema.optional(Schema.Array(Schema.String)),
  /** The message of the group in which a bot asked for what this is part of: it was said to that bot. */
  under: Schema.optional(Schema.String),
  /** At most one of each author. */
  reactions: Schema.optional(Schema.Array(BotReaction)),
  /** The paths of the images the user sent with it. */
  images: Schema.optional(Schema.Array(Schema.String)),
  /** The message the user answers with it. */
  reply: Schema.optional(BotQuote),
  pinnedAt: Schema.optional(Schema.Number),
});
export type BotMessage = typeof BotMessage.Type;

/** A message of the user's that its bot or group gets once it is resumed. It is in no chat until then. */
export const BotWaiting = Schema.Struct({
  id: Schema.String,
  /** The bot whose main chat it is for, or the thread or the group. */
  chatId: Schema.String,
  text: Schema.optional(Schema.String),
  images: Schema.optional(Schema.Array(Schema.String)),
  reply: Schema.optional(BotQuote),
  at: Schema.Number,
});
export type BotWaiting = typeof BotWaiting.Type;

/** A way of working the user approved for a bot. */
export const BotSkill = Schema.Struct({
  name: Schema.String,
  /** When to use it, in one line. */
  when: Schema.String,
  text: Schema.String,
  /** Who wrote it. */
  by: Schema.Literal("user", "bot"),
  at: Schema.Number,
});
export type BotSkill = typeof BotSkill.Type;

/** A header or a variable of a server. A secret one's value only ever goes to pocketd; without it, the one kept stays. */
export const BotServerValue = Schema.Struct({
  name: Schema.NonEmptyString,
  value: Schema.optional(Schema.String),
  secret: Schema.optional(Schema.Boolean),
});
export type BotServerValue = typeof BotServerValue.Type;

/** An MCP server that only this bot's sessions have: at `url`, or started as `command`. */
export const BotServer = Schema.Struct({
  name: Schema.NonEmptyString,
  url: Schema.optional(Schema.String),
  headers: Schema.optional(Schema.Array(BotServerValue)),
  command: Schema.optional(Schema.String),
  args: Schema.optional(Schema.Array(Schema.String)),
  env: Schema.optional(Schema.Array(BotServerValue)),
  /** Its tools that run unasked. bots.server.set can only take some away. */
  allowed: Schema.optional(Schema.Array(Schema.String)),
});
export type BotServer = typeof BotServer.Type;

/** What the user writes to a bot or a group: a text, images, or both. */
export const said = {
  /** The client picks messageId, so a retry says nothing twice. */
  messageId: LocalId,
  text: Schema.optional(Schema.String),
  /** Paths in pocketd's attachments folder. */
  images: Schema.optional(Schema.Array(Schema.String).pipe(Schema.maxItems(10))),
  /** The message of the same chat it answers. */
  replyTo: Schema.optional(Schema.String),
};

/** Which messages of a chat: the newest, or those before the seq `before`. */
export const chatPage = {
  before: Schema.optional(Schema.Number),
  limit: Schema.optional(Schema.Int.pipe(Schema.between(1, 200))),
  /** Only those with these words, in any case. */
  words: Schema.optional(Schema.String),
  /** Only those the user pinned. */
  pinned: Schema.optional(Schema.Boolean),
};

const FolderColor = Schema.Literal("blue", "red", "green", "amber", "purple", "gray");

/** A named box of bots and groups. Its name is its own, in any case. */
export const BotFolder = Schema.Struct({
  name: Schema.String,
  color: FolderColor,
  /** An emoji; absent for a folder in its color. */
  icon: Schema.optional(Schema.String),
  /** The ids of the bots and groups in it. Each is in one folder at most. */
  members: Schema.Array(Schema.String),
});
export type BotFolder = typeof BotFolder.Type;

const folderVerb = <T extends string, F extends Schema.Struct.Fields>(type: T, fields: F) =>
  Schema.Struct({ type: Schema.Literal(type), id: Schema.String, ...fields });

const verb = <T extends string, F extends Schema.Struct.Fields>(type: T, fields: F) =>
  Schema.Struct({ type: Schema.Literal(type), id: Schema.String, botId: LocalId, ...fields });

export const BotsClient = [
  /** The client picks botId, so a retry makes no second bot. */
  verb("bots.create", {
    name: Schema.NonEmptyString,
    /** Becomes the bot's first soul. */
    purpose: Schema.optional(Schema.String),
    project: Schema.optional(Schema.String),
    provider: Schema.NonEmptyString,
    model: Schema.optional(Schema.String),
    effort: Schema.optional(Schema.String),
    access: PhoneAccess,
    shape: Schema.optional(Schema.String),
    color: Schema.optional(Schema.String),
    /** The language the bot greets its user in, as a BCP 47 tag. Without it the bot waits to be spoken to. */
    greetIn: Schema.optional(Schema.String),
  }),
  /** A bot as `from` is, with its automations switched off and without its chats. Answered with bots.created. */
  verb("bots.duplicate", {
    from: Schema.NonEmptyString,
    name: Schema.NonEmptyString,
    shape: Schema.optional(Schema.String),
    color: Schema.optional(Schema.String),
    /** Whether it remembers what `from` does. */
    memory: Schema.optional(Schema.Boolean),
    greetIn: Schema.optional(Schema.String),
  }),
  /** Has the bot work on title in a new thread. The client picks threadId, so a retry starts no second one. */
  verb("bots.thread.start", { threadId: LocalId, title: Schema.NonEmptyString }),
  /** Absent fields stay as they are; an empty project is none. */
  verb("bots.update", {
    name: Schema.optional(Schema.NonEmptyString),
    project: Schema.optional(Schema.String),
    provider: Schema.optional(Schema.String),
    model: Schema.optional(Schema.String),
    effort: Schema.optional(Schema.String),
    access: Schema.optional(PhoneAccess),
    notifyNeeds: Schema.optional(Schema.Boolean),
    notifyDone: Schema.optional(Schema.Boolean),
    queue: Schema.optional(Schema.Boolean),
    tidy: Schema.optional(Tidiness),
    followUps: Schema.optional(Schema.Boolean),
    checkIn: Schema.optional(Schema.Boolean),
  }),
  verb("bots.pause", { paused: Schema.Boolean }),
  verb("bots.delete", {}),
  verb("bots.memory.get", {}),
  verb("bots.tools.get", {}),
  /** Starts the sessions that run without the bot's latest servers again, each once it is between turns. */
  verb("bots.tools.restart", {}),
  /** Adds a skill, or puts it in the place of the one of that name. */
  verb("bots.skill.set", { name: Schema.NonEmptyString, when: Schema.NonEmptyString, text: Schema.NonEmptyString }),
  verb("bots.skill.delete", { name: Schema.NonEmptyString }),
  verb("bots.skill.answer", { proposalId: Schema.NonEmptyString, add: Schema.Boolean }),
  /** Adds a server, or puts it in the place of the one of that name. */
  verb("bots.server.set", { server: BotServer }),
  verb("bots.server.delete", { name: Schema.NonEmptyString }),
  /** Connects to the server. Answered with bots.server.tested, or an error that says why it doesn't work. */
  verb("bots.server.test", { name: Schema.NonEmptyString }),
  verb("bots.soul.set", { text: Schema.String }),
  /** Without lineId it adds a line; with it, it replaces that line, or forgets it when text is empty. */
  verb("bots.memory.set", { lineId: Schema.optional(Schema.String), text: Schema.String }),
  verb("bots.memory.undo", { lineId: Schema.NonEmptyString }),
  /** Acknowledged once it has tidied. */
  verb("bots.memory.tidy", {}),
  verb("bots.tidy.undo", { tidyId: Schema.NonEmptyString }),
  /** An open one with `until` is brought up again then. */
  verb("bots.followup.set", { followUpId: Schema.NonEmptyString, state: FollowUpState, until: Schema.optional(Schema.Number) }),
  verb("bots.thread.done", { threadId: Schema.NonEmptyString, done: Schema.Boolean }),
  verb("bots.thread.rename", { threadId: Schema.NonEmptyString, title: Schema.NonEmptyString }),
  verb("bots.thread.delete", { threadId: Schema.NonEmptyString }),
  /** Messages of the thread, or of the main chat without one. */
  verb("bots.chat.get", { threadId: Schema.optional(Schema.String), ...chatPage }),
  verb("bots.send", { threadId: Schema.optional(Schema.String), ...said }),
  /** Takes back a message that still waits. */
  verb("bots.unsend", { messageId: Schema.NonEmptyString }),
  verb("bots.pin", { messageId: Schema.NonEmptyString, pinned: Schema.Boolean }),
  verb("bots.stop", { threadId: Schema.optional(Schema.String) }),
  /** Has what waits for the usage limit go on now. */
  verb("bots.goOn", { threadId: Schema.optional(Schema.String) }),
  verb("bots.steps.get", { messageId: Schema.NonEmptyString }),
  /** Takes the place of the user's emoji there; an empty one takes it off. */
  verb("bots.react", { messageId: Schema.NonEmptyString, emoji: Schema.Union(BotEmoji, Schema.Literal("")) }),
  /** Changes the folder `was`, or the one that has `name` already, else makes it. Absent fields stay as they are. */
  folderVerb("bots.folder.set", {
    was: Schema.optional(Schema.String),
    name: Schema.NonEmptyString,
    color: Schema.optional(FolderColor),
    icon: Schema.optional(Schema.String),
  }),
  /** What is in it stays, in no folder. */
  folderVerb("bots.folder.delete", { name: Schema.NonEmptyString }),
  /** Moves bots and groups into the folder `name`, or out of theirs without one. */
  folderVerb("bots.folder.put", { name: Schema.optional(Schema.String), members: Schema.Array(Schema.String).pipe(Schema.minItems(1)) }),
] as const;

export const BotsServer = [
  /** Sent whole on hello and on each change. */
  Schema.Struct({ type: Schema.Literal("bots.list"), bots: Schema.Array(Bot), threads: Schema.Array(BotThread) }),
  /** In the order they were made, sent whole on hello and on each change. */
  Schema.Struct({ type: Schema.Literal("bots.folders"), folders: Schema.Array(BotFolder) }),
  /** Oldest message first; `older` says there are more before them. */
  Schema.Struct({
    type: Schema.Literal("bots.chat"),
    id: Schema.String,
    botId: Schema.String,
    threadId: Schema.optional(Schema.String),
    messages: Schema.Array(BotMessage),
    older: Schema.Boolean,
  }),
  /** Every message that waits for a paused bot or group, in the order written, sent whole on hello and on each change. */
  Schema.Struct({ type: Schema.Literal("bots.waiting"), messages: Schema.Array(BotWaiting) }),
  /** A message added or changed. */
  Schema.Struct({ type: Schema.Literal("bots.message"), botId: Schema.String, message: BotMessage }),
  /** What the thread, or the main chat without one, does now: its latest thought, or the tool call it runs. No item is
   * nothing that has a name. Sent on hello for each at work, and on each change. */
  Schema.Struct({
    type: Schema.Literal("bots.doing"),
    botId: Schema.String,
    threadId: Schema.optional(Schema.String),
    item: Schema.optional(TimelineItem),
  }),
  Schema.Struct({
    type: Schema.Literal("bots.steps"),
    id: Schema.String,
    botId: Schema.String,
    messageId: Schema.String,
    items: Schema.Array(TimelineItem),
  }),
  Schema.Struct({ type: Schema.Literal("bots.created"), id: Schema.String, botId: Schema.String, agentId: Schema.String }),
  Schema.Struct({
    type: Schema.Literal("bots.memory"),
    id: Schema.String,
    botId: Schema.String,
    soul: Schema.String,
    lines: Schema.Array(MemoryLine),
    /** Newest first. */
    tidies: Schema.optional(Schema.Array(BotTidy)),
  }),
  /** Sent whole on hello for each bot that has some, and on each change; open ones first. */
  Schema.Struct({ type: Schema.Literal("bots.followups"), botId: Schema.String, items: Schema.Array(FollowUp) }),
  Schema.Struct({ type: Schema.Literal("bots.memory.changed"), botId: Schema.String }),
  Schema.Struct({
    type: Schema.Literal("bots.tools"),
    id: Schema.String,
    botId: Schema.String,
    skills: Schema.Array(BotSkill),
    /** Those that wait for the user, oldest first. */
    proposals: Schema.Array(BotSkillProposal),
    servers: Schema.Array(BotServer),
    /** The sessions that started before the servers last changed, and those of them that start again after their turn. */
    behind: Schema.Array(Schema.String),
    restarting: Schema.Array(Schema.String),
  }),
  Schema.Struct({ type: Schema.Literal("bots.tools.changed"), botId: Schema.String }),
  Schema.Struct({
    type: Schema.Literal("bots.server.tested"),
    id: Schema.String,
    botId: Schema.String,
    name: Schema.String,
    tools: Schema.Array(Schema.Struct({ name: Schema.String, description: Schema.optional(Schema.String) })),
  }),
] as const;
