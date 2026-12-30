"""Read only the private null sink monitor. Persist tone IDs and times, never PCM."""
import pathlib
import subprocess
import sys
import time
import numpy as np


def now():
    return time.monotonic_ns() // 1000000


fmt = ['--format=s16le', '--rate=48000', '--channels=1', '--latency-msec=20']


def calibration(log):
    # Includes the process startup and pulse playback path, so do NOT subtract this
    # round trip as if it were just the monitor latency.
    wave = np.sin(2*np.pi*3500*np.arange(9600)/48000)
    log.write('reference %d\n' % now())
    subprocess.run(['pacat', '-d', 'live', *fmt], input=(wave*20000).astype('<i2').tobytes(), check=True)


def capture(log):
    proc = subprocess.Popen(['parec', '-d', 'live.monitor', *fmt], stdout=subprocess.PIPE)
    try:
        for _ in range(7500):
            data = proc.stdout.read(960)
            stamp = now()
            if len(data) != 960:
                raise RuntimeError('monitor stopped')
            block = np.frombuffer(data, dtype='<i2').astype(float)
            if np.max(np.abs(block)) < 30:
                continue
            spectrum = np.abs(np.fft.rfft(block * np.hanning(480), n=4800))
            hz = int(np.argmax(spectrum))*10
            if spectrum.max() > 6*np.linalg.norm(block):
                log.write('%d %d\n' % (stamp, hz))
    finally:
        proc.terminate()
        proc.wait()


if __name__ == '__main__':
    with pathlib.Path(sys.argv[2]).open('a', buffering=1) as log:
        if sys.argv[1] == 'capture':
            capture(log)
        else:
            calibration(log)
