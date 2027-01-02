"""Only observe readiness of the existing isolated runner KVM device."""
import errno
import os
import stat
import time


def ready(open_device=os.open, inspect=os.fstat, close=os.close,
          now=time.monotonic, sleep=time.sleep, emit=print):
    deadline = now() + 13
    while True:
        try:
            fd = open_device("/dev/kvm", os.O_RDWR | os.O_CLOEXEC | os.O_NONBLOCK | os.O_NOFOLLOW)
        except OSError as exc:
            if exc.errno not in (errno.ENOENT, errno.EACCES, errno.EPERM):
                emit("KVM_OPEN_ERROR errno=" + str(exc.errno), flush=True)
                return 1
            reason = errno.errorcode[exc.errno]
        else:
            try:
                if not stat.S_ISCHR(inspect(fd).st_mode):
                    emit("KVM_WRONG_DEVICE", flush=True)
                    return 1
            finally:
                close(fd)
            emit("KVM_READY nonprivileged_open=true", flush=True)
            return 0
        left = deadline - now()
        if left <= 0:
            emit("KVM_NOT_READY reason=" + reason, flush=True)
            return 1
        sleep(min(0.2, left))


if __name__ == "__main__":
    raise SystemExit(ready())
