package com.courier.modules.company.domain;

import com.courier.shared.security.TickAction;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class UserMenuGrantTest {

    @Test
    void nullBoxFollowsRole() {
        UserMenuGrant g = new UserMenuGrant();
        g.setCanRead(null);
        g.setCanCreate(Boolean.FALSE);
        g.setCanDownload(Boolean.TRUE);

        assertThat(g.choice(TickAction.READ)).isNull();
        assertThat(g.choice(TickAction.CREATE)).isFalse();
        assertThat(g.choice(TickAction.DOWNLOAD)).isTrue();
    }

    @Test
    void roleMenuAllowsDownloadOnlyWhenTicked() {
        RoleMenu r = new RoleMenu();
        r.setCanRead(true);

        assertThat(r.allows(TickAction.READ)).isTrue();
        assertThat(r.allows(TickAction.DOWNLOAD)).isFalse();
        r.setCanDownload(true);
        assertThat(r.allows(TickAction.DOWNLOAD)).isTrue();
    }

    @Test
    void menuItemWithoutModuleCanStillBeALeaf() {
        MenuItem m = new MenuItem();
        m.setLeaf(true);

        assertThat(m.isLeaf()).isTrue();
        assertThat(m.isGroup()).isFalse();
    }
}
