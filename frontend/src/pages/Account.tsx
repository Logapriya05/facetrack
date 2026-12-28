import { useAuth } from "../auth";
import { SimpleForm } from "../components/SimpleForm";
import { Card } from "../components/Ui";

export function Account() {
  const { me, changePassword } = useAuth();
  return (
    <Card title="Change password">
      <p className="muted small">Signed in as {me?.email}. Changing the password signs you out on every other device.</p>
      <SimpleForm submitLabel="Change password" fields={[
        { name: "currentPassword", label: "Current password", type: "password", autoComplete: "current-password" },
        { name: "newPassword", label: "New password (8+)", type: "password", autoComplete: "new-password" },
        { name: "repeat", label: "New password again", type: "password", autoComplete: "new-password" }]}
        onSubmit={async (v) => {
          if (v.newPassword !== v.repeat) throw new Error("The two new passwords are different");
          await changePassword(v.currentPassword, v.newPassword);
        }} />
    </Card>
  );
}
