package com.terrascope.processes;

import com.terrascope.model.process.ProcessInfo;
import com.terrascope.model.process.ProcessSnapshot;
import com.terrascope.service.ProcessService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** The real module on this computer (native Windows calls). Opt in with {@code -Dterrascope.it=true}. */
@EnabledIfSystemProperty(named = "terrascope.it", matches = "true")
class ProcessLiveTest {

    @Test
    void thisComputersProcessesAreRead() throws Exception {
        try (ProcessModule module = ProcessModule.create()) {
            ProcessService service = module.processes();
            assertTrue(service.availability().available());
            CountDownLatch two = new CountDownLatch(2);
            AtomicReference<ProcessSnapshot> last = new AtomicReference<>();
            try (ProcessService.Monitor ignored = service.monitor(s -> {
                last.set(s);
                two.countDown();
            })) {
                assertTrue(two.await(10, TimeUnit.SECONDS));
            }
            ProcessSnapshot s = last.get();
            assertTrue(s.processes().size() > 20);
            ProcessInfo self = s.processes().stream().filter(ProcessInfo::self).findFirst().orElseThrow();
            assertTrue(self.memoryBytes() > 0);
            assertTrue(self.threads() > 1);
            assertTrue(!self.path().isEmpty());
            assertTrue(s.performance().memoryTotalBytes() > 0);
            assertTrue(!s.performance().cores().isEmpty());
            assertTrue(s.processes().stream().anyMatch(p -> p.name().equalsIgnoreCase("explorer.exe")
                    || p.name().equalsIgnoreCase("svchost.exe")));
            assertTrue(service.details(self.pid(), self.started()) != null);
        }
    }
}
