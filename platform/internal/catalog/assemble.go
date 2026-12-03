package catalog

import (
	"context"
	"fmt"
	"strings"

	"siplink/internal/i18n"
	"siplink/internal/provision"
	"siplink/internal/rules"
	"siplink/internal/secret"
	"siplink/internal/store"
)

// Platform is what documents take from the server's configuration.
type Platform struct {
	Name    string
	SyncURL string
	Hosted  Hosted
	CAPEMs  []string // the platform's own CAs, first in caCertificates (§3.5.2)
	Box     *secret.Box
	LDAPKey [32]byte
}

// ServerKey is the part of a revision key that comes from the server's configuration.
func (p Platform) ServerKey() string {
	return secret.HashHex(strings.Join([]string{p.Name, p.SyncURL, p.Hosted.Host, fmt.Sprint(p.Hosted.Port),
		p.Hosted.Suffix, fmt.Sprint(p.Hosted.RequireTLS), strings.Join(p.CAPEMs, "")}, "\x00"))[:16]
}

// Assemble gathers everything a client's document is made of (§3.5.8 steps 1–4):
// the configuration template, the client's own values, derived hosted directories and
// the key template. Stored passwords are opened here.
func Assemble(ctx context.Context, st *store.Store, p Platform, c *store.Client) (provision.Input, error) {
	var in provision.Input
	region, err := st.RegionByID(ctx, c.RegionID)
	if err != nil {
		return in, err
	}
	tpl, err := st.ClientTemplateByID(ctx, c.ClientTemplateID)
	if err != nil {
		return in, err
	}
	cfg, err := st.ConfigTemplateByID(ctx, tpl.ConfigTemplateID)
	if err != nil {
		return in, err
	}
	in.Platform = provision.PlatformInfo{Name: p.Name, SyncURL: p.SyncURL}
	in.Client = provision.ClientInfo{Name: c.Name, Region: region.Name}
	in.RefreshMinutes, in.ConfigPasswordHash = cfg.RefreshMinutes, cfg.ConfigPasswordHash
	in.Settings = ParseSettings(cfg.SettingsJSON)
	for _, o := range []struct{ v, dst *string }{{c.ForwardAlways, &in.Settings.ForwardAlways},
		{c.ForwardBusy, &in.Settings.ForwardBusy}, {c.ForwardNoAnswer, &in.Settings.ForwardNoAnswer}} {
		if o.v != nil {
			*o.dst = *o.v
		}
	}
	in.Codecs = ParseCodecs(cfg.CodecsJSON)
	in.CACertificates = append(in.CACertificates, p.CAPEMs...)
	in.CACertificates = append(in.CACertificates, MergeCAs(cfg.CAPEMs)...)

	// Accounts: one per profile the client has credentials for.
	profiles, err := st.Profiles(ctx, cfg.ID)
	if err != nil {
		return in, err
	}
	creds, err := st.Credentials(ctx, c.ID)
	if err != nil {
		return in, err
	}
	accountKey := map[int64]string{}   // profile id → account key
	accountName := map[string]string{} // profile name (lower case) → the client's account name
	for _, prof := range profiles {
		k := creds[prof.ID]
		if k == nil {
			continue
		}
		password := ""
		if k.PasswordEnc != "" {
			b, err := p.Box.Open(k.PasswordEnc, store.CredentialAAD(c.ID, prof.ID))
			if err != nil {
				return in, fmt.Errorf("credential %d/%d: %w", c.ID, prof.ID, err)
			}
			password = string(b)
		}
		draft := CredentialDraft(prof, store.CredentialInput{Username: k.Username, AuthUser: k.AuthUser, Password: password,
			DisplayName: k.DisplayName, AccountName: k.AccountName})
		key := fmt.Sprintf("p%d", prof.ID)
		accountKey[prof.ID], accountName[strings.ToLower(prof.Name)] = key, draft.Name
		in.Accounts = append(in.Accounts, provision.KeyedAccount{Key: key, Draft: draft, Default: prof.IsDefault})
	}

	// Directories in template order.
	dirs, err := st.Directories(ctx, cfg.ID)
	if err != nil {
		return in, err
	}
	clientPass, err := st.DirectoryPasswords(ctx, c.ID)
	if err != nil {
		return in, err
	}
	for _, d := range dirs {
		var l rules.LdapDirectory
		if d.Kind == store.KindHosted {
			if d.BookID == nil {
				continue
			}
			b, err := st.BookByID(ctx, *d.BookID)
			if err != nil {
				return in, err
			}
			bindDN, password := "uid="+c.PublicID+",ou=clients,"+p.Hosted.Suffix, secret.LDAPPassword(p.LDAPKey, c.PublicID, c.LDAPGeneration)
			if d.LDAPAccountID != nil {
				if bindDN, password, err = serviceAccount(ctx, st, p, c, cfg, d, b, clientPass, &in); err != nil {
					return in, err
				}
			}
			var ok bool
			if l, ok = p.Hosted.HostedLdap(d, b, bindDN, password); !ok {
				// The template got the book while the LDAP host was a name. Without the TLS
				// that is required there is no directory, and the problem keeps the document
				// from being sent.
				in.Problems = append(in.Problems, provision.DirectoryProblem(HostedName(d, b), rules.HostedNeedsName))
				continue
			}
		} else {
			if d.External == nil {
				continue
			}
			password, err := directoryPassword(p.Box, c.ID, d, clientPass)
			if err != nil {
				return in, err
			}
			l = LdapOf(d, password)
		}
		if d.LineProfileID != nil {
			l.Line = accountKey[*d.LineProfileID]
		}
		in.Directories = append(in.Directories, provision.KeyedDirectory{Key: fmt.Sprintf("d%d", d.ID), Dir: l})
	}

	// Keys: lines name profiles in the template and become the client's account names.
	if tpl.KeyTemplateID != nil {
		keys, err := st.Keys(ctx, *tpl.KeyTemplateID)
		if err != nil {
			return in, err
		}
		for _, k := range keys {
			s := KeyShortcut(k)
			if s.Line != "" {
				s.Line = accountName[strings.ToLower(s.Line)] // "" (default account) when the client lacks it
			}
			in.Shortcuts = append(in.Shortcuts, s)
		}
	}
	return in, nil
}

// serviceAccount gives the bind DN and password of a hosted book bound by hand with a
// service account. What no longer holds since the template was saved (account disabled,
// grant withdrawn, password reset) becomes a problem of the document instead of a silent
// failure.
func serviceAccount(ctx context.Context, st *store.Store, p Platform, c *store.Client, cfg *store.ConfigTemplate,
	d *store.Directory, b *store.Book, clientPass map[int64]string, in *provision.Input) (bindDN, password string, err error) {
	a, err := st.LDAPAccountByID(ctx, *d.LDAPAccountID)
	if err != nil {
		return "", "", err
	}
	if password, err = directoryPassword(p.Box, c.ID, d, clientPass); err != nil {
		return "", "", err
	}
	if err := HostedAccountProblem(d, b, a, cfg.RegionID); err != nil {
		in.Problems = append(in.Problems, provision.DirectoryProblem(HostedName(d, b), i18n.MsgOf(err)))
	} else if password != "" && secret.HashHex(password) != a.PasswordHash {
		in.Problems = append(in.Problems, provision.DirectoryProblem(HostedName(d, b), i18n.M("catalog.hosted.password_mismatch", "account", a.Name)))
	}
	return AccountBindDN(a.Name, p.Hosted.Suffix), password, nil
}

// directoryPassword opens the password a use of a directory binds with: the one kept for
// every client, or the client's own for this use.
func directoryPassword(box *secret.Box, clientID int64, d *store.Directory, clientPass map[int64]string) (string, error) {
	mode, enc, aad := d.Password()
	switch mode {
	case PasswordTemplate:
	case PasswordClient:
		enc, aad = clientPass[d.ID], store.DirectoryPasswordAAD(clientID, d.ID)
	default:
		enc = ""
	}
	if enc == "" {
		return "", nil
	}
	b, err := box.Open(enc, aad)
	if err != nil {
		return "", fmt.Errorf("directory %d password: %w", d.ID, err)
	}
	return string(b), nil
}
