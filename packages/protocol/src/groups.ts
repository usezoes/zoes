import { Schema } from "effect";
import { BotEmoji, BotMessage, chatPage, said } from "./bots.js";
import { LocalId } from "./locals.js";
import { TimelineItem } from "./timeline.js";

/** A bot of a group, or one that left, with the name and the face it had then. */
export const GroupMember = Schema.Struct({
  botId: Schema.String,
  /** Its session in the group; absent while it has none. */
  agentId: Schema.optional(Schema.String),
  /** When that session, whose turn the account's usage limit ended, goes on by itself. */
  limitedUntil: Schema.optional(Schema.Number),
  left: Schema.optional(Schema.Boolean),
  name: Schema.optional(Schema.String),
  shape: Schema.optional(Schema.String),
  color: Schema.optional(Schema.String),
});
export type GroupMember = typeof GroupMember.Type;

/** A chat of the user with several bots. */
export const BotGroup = Schema.Struct({
  id: Schema.String,
  /** Absent for one that goes by its members' names. */
  name: Schema.optional(Schema.String),
  purpose: Schema.optional(Schema.String),
  /** The bot that answers what is for no other; absent once every member has left. */
  lead: Schema.optional(Schema.String),
  /** Tell the user when a bot answers them or needs them. */
  notify: Schema.optional(Schema.Boolean),
  createdAt: Schema.Number,
  members: Schema.Array(GroupMember),
});
export type BotGroup = typeof BotGroup.Type;

/** What a group remembers, told to each of its bots. */
export const GroupFact = Schema.Struct({
  id: Schema.String,
  text: Schema.String,
  /** The bot that wrote it down, or "user". */
  by: Schema.String,
  /** What the user said that it is from. */
  messageId: Schema.optional(Schema.String),
  at: Schema.Number,
});
export type GroupFact = typeof GroupFact.Type;

const verb = <T extends string, F extends Schema.Struct.Fields>(type: T, fields: F) =>
  Schema.Struct({ type: Schema.Literal(type), id: Schema.String, groupId: LocalId, ...fields });

const MAX_BOTS = 8;
const MAX_FACT = 500;

export const GroupsClient = [
  /** The client picks groupId, so a retry makes no second group. The first bot leads unless `lead` names another. */
  verb("groups.create", {
    name: Schema.optional(Schema.String),
    purpose: Schema.optional(Schema.String),
    lead: Schema.optional(Schema.String),
    notify: Schema.optional(Schema.Boolean),
    botIds: Schema.Array(Schema.String).pipe(Schema.minItems(2), Schema.maxItems(MAX_BOTS)),
  }),
  /** Absent fields stay as they are. A bot missing from `botIds` leaves. */
  verb("groups.update", {
    name: Schema.optional(Schema.String),
    purpose: Schema.optional(Schema.String),
    lead: Schema.optional(Schema.String),
    notify: Schema.optional(Schema.Boolean),
    botIds: Schema.optional(Schema.Array(Schema.String).pipe(Schema.minItems(1), Schema.maxItems(MAX_BOTS))),
  }),
  verb("groups.delete", {}),
  verb("groups.chat.get", chatPage),
  /** `@name` and `@all` in the text say who answers, else the bot that said what it replies to does. */
  verb("groups.send", said),
  /** Takes back a message that still waits. */
  verb("groups.unsend", { messageId: Schema.NonEmptyString }),
  verb("groups.pin", { messageId: Schema.NonEmptyString, pinned: Schema.Boolean }),
  /** Stops every bot of the group, with the threads they started for it. */
  verb("groups.stop", {}),
  /** Has every bot that waits for its usage limit go on now. */
  verb("groups.goOn", {}),
  verb("groups.steps.get", { messageId: Schema.NonEmptyString }),
  verb("groups.react", { messageId: Schema.NonEmptyString, emoji: Schema.Union(BotEmoji, Schema.Literal("")) }),
  verb("groups.facts.get", {}),
  /** Without `factId` a new one; an empty text takes the one it names away. */
  verb("groups.fact.set", { factId: Schema.optional(Schema.String), text: Schema.String.pipe(Schema.filter(t => [...t].length <= MAX_FACT)) }),
] as const;

export const GroupsServer = [
  /** Sent whole on hello and on each change. */
  Schema.Struct({ type: Schema.Literal("groups.list"), groups: Schema.Array(BotGroup) }),
  Schema.Struct({
    type: Schema.Literal("groups.chat"),
    id: Schema.String,
    groupId: Schema.String,
    messages: Schema.Array(BotMessage),
    older: Schema.Boolean,
  }),
  /** A message added or changed. */
  Schema.Struct({ type: Schema.Literal("groups.message"), groupId: Schema.String, message: BotMessage }),
  /** All that goes on in a group, sent on hello for each at work and on each change. */
  Schema.Struct({
    type: Schema.Literal("groups.doing"),
    groupId: Schema.String,
    /** It is being worked out whom a message is for. */
    choosing: Schema.optional(Schema.Boolean),
    /** Those at work, and with `waits` those whose turn comes. */
    bots: Schema.Array(
      Schema.Struct({ botId: Schema.String, waits: Schema.optional(Schema.Boolean), item: Schema.optional(TimelineItem) }),
    ),
  }),
  Schema.Struct({
    type: Schema.Literal("groups.steps"),
    id: Schema.String,
    groupId: Schema.String,
    messageId: Schema.String,
    items: Schema.Array(TimelineItem),
  }),
  Schema.Struct({ type: Schema.Literal("groups.facts"), id: Schema.String, groupId: Schema.String, facts: Schema.Array(GroupFact) }),
  /** Fetch them again. */
  Schema.Struct({ type: Schema.Literal("groups.facts.changed"), groupId: Schema.String }),
] as const;
