package web

import (
	"net/http"
	"strings"
	"testing"

	"siplink/internal/rules"
	"siplink/internal/store"
)

// TestHostedNeedsNameAfterHostChange: a template got a hosted directory while the
// platform's LDAP host was a name; then the host becomes a literal address while TLS is
// required. A bound phone keeps its last valid document and never gets one with the
// directory unencrypted, a new phone cannot enroll, and the client page says why.
func TestHostedNeedsNameAfterHostChange(t *testing.T) {
	h := newHarness(t)
	east := h.region("华东")
	f := h.fixture("标准", nil)
	root, _ := h.loggedIn("root", store.RoleSuper)
	id, token := newClient(t, root, f, "前台", east, "1001")
	code, body, _ := h.deviceCall("/p/"+token, "", "")
	if code != http.StatusOK {
		t.Fatalf("enroll: %d %s", code, body)
	}
	doc := decode(t, body)

	const address = "192.0.2.10"
	h.srv.Cfg.LDAPPublicHost = address // the platform started again with an address
	if code, _, _ := h.deviceCall("/api/device/v1/sync", doc.DeviceKey, doc.Version); code != http.StatusNoContent {
		t.Errorf("sync with the last valid document: %d", code)
	}
	code, body, _ = h.deviceCall("/api/device/v1/sync", doc.DeviceKey, "")
	if code != http.StatusOK || decode(t, body).Version != doc.Version {
		t.Errorf("sync without have: %d", code)
	}
	if code == http.StatusOK {
		for _, d := range decode(t, body).Directories {
			if d.Host == address || d.Security != rules.LdapSecurityStartTLS {
				t.Errorf("directory %s: %s %s", d.Name, d.Host, d.Security)
			}
		}
	}
	if rep, _ := h.st.ClientReport(t.Context(), id); rep == nil || rep.BuildError == "" {
		t.Error("the client is not flagged")
	}
	r := root.get("/clients/" + itoa(id))
	if !strings.Contains(r.body, zhText("clients.detail.invalid")) || !strings.Contains(r.body, "通讯录「内部」") ||
		!strings.Contains(r.body, "SIPLINK_LDAP_REQUIRE_TLS=false") {
		t.Error("the client page does not say why")
	}

	_, token = newClient(t, root, f, "后台", east, "1002")
	if code, body, _ := h.deviceCall("/p/"+token, "", ""); code != http.StatusConflict || !strings.Contains(body, "invalid_configuration") {
		t.Errorf("enrollment: %d", code) // a document in the body holds passwords
	}
}
