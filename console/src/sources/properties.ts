export type Contact = {
  id: string;
  account: string;
  name: string;
  organization: string;
};
export type Properties = {
  token: string;
  description: string;
  updated: string;
  assigned: boolean;
  mine: boolean;
  owner?: Contact | null;
};
export type Ownership = "" | "mine" | "assigned" | "vacant";

export function contactName(contact: Contact) {
  return (
    [contact.name, contact.account].filter(Boolean).join(" · ") ||
    "账号 " + contact.id
  );
}
export function ownerName(card?: Properties) {
  if (!card?.assigned) return "未分配";
  if (card.mine) return "我负责";
  return card.owner ? contactName(card.owner) : "已分配";
}
export function byOwner(card: Properties | undefined, scope: Ownership) {
  switch (scope) {
    case "mine":
      return !!card?.mine;
    case "assigned":
      return !!card?.assigned;
    case "vacant":
      return !card?.assigned;
    default:
      return true;
  }
}
export function propertyText(card?: Properties) {
  return [
    ownerName(card),
    card?.owner ? contactName(card.owner) : "",
    card?.description,
  ].join(" ");
}
