package provision_test

import (
	"context"
	"testing"

	"siplink/internal/catalog"
	"siplink/internal/i18n"
	"siplink/internal/provision"
	"siplink/internal/rules"
	"siplink/internal/secret"
	"siplink/internal/store"
)

// TestHostedNeedsNameAtAssembly: a hosted directory a template already has (added while
// the platform's LDAP host was a name) is never put into a document unencrypted once the
// host is a literal address and TLS is required. It is a problem of the document instead,
// so the document is not sent: with derived credentials and with a service account alike.
func TestHostedNeedsNameAtAssembly(t *testing.T) {
	const address = "192.0.2.10"
	want := i18n.For(i18n.Source).Msg(provision.DirectoryProblem("员工通讯录", rules.HostedNeedsName))
	check := func(name string, d *provision.Document, problems []string) {
		t.Helper()
		if len(problems) != 1 || problems[0] != want {
			t.Errorf("%s: problems %q", name, problems)
		}
		for _, dir := range d.Directories {
			if dir.Host == address {
				t.Errorf("%s: hosted directory in the document: %s %s %q", name, dir.Name, dir.Security, dir.BindDn) // no password
			}
		}
	}

	w := newWorld(t, address, true)
	c, _ := full(t, w)
	d, problems := w.document(c)
	check("derived credentials", d, problems)
	if len(d.Directories) != 3 {
		t.Errorf("the external directories: %d", len(d.Directories))
	}

	ctx := context.Background()
	w = newWorld(t, address, true)
	cfg := w.config("手动", nil)
	p := w.profile(cfg, "总部", "pbx.example.com", "UDP", true)
	book := &store.Book{Slug: "staff", Name: "员工通讯录"}
	w.must(w.st.CreateBook(ctx, book, 500))
	pw := secret.RandomText(32) // made at test time, never printed
	acct := &store.LDAPAccount{Name: "desk-phones", PasswordHash: secret.HashHex(pw), BookIDs: []int64{book.ID}}
	w.must(w.st.CreateLDAPAccount(ctx, acct))
	dir := &store.Directory{TemplateID: cfg.ID, Kind: store.KindHosted, BookID: &book.ID, Enabled: true,
		PasswordMode: catalog.PasswordTemplate, MaxResults: 50, LDAPAccountID: &acct.ID}
	w.must(w.st.SaveDirectory(ctx, dir, rules.MaxDirectories, func(id int64) (string, error) {
		return w.box.Seal([]byte(pw), secret.AAD("template_directories", id, "password_enc"))
	}))
	tpl := &store.ClientTemplate{Name: "手动", ConfigTemplateID: cfg.ID}
	w.must(w.st.CreateClientTemplate(ctx, tpl))
	c = w.client("man", tpl, []store.CredentialInput{{ProfileID: p.ID, Username: "1001", Password: "test-password-1001"}}, nil, nil)
	d, problems = w.document(c)
	check("service account", d, problems)
}
