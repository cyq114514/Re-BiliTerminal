"""Private, per-job, emulator-only test CA and HTTPS endpoint; do not install as a system CA.
Backdate the fixture's start to avoid host/guest clock drift; do not change Android certificate verification.
"""
import datetime as dt
import ipaddress, os, sys
from pathlib import Path
from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import rsa
from cryptography.x509.oid import NameOID, ExtendedKeyUsageOID

def main(directory):
    # The workflow exports only the public CA as an instrumentation argument; no secrets are assets.
    directory=Path(directory); assert directory.is_dir()
    os.umask(0o077)
    now=dt.datetime.now(dt.timezone.utc)
    begin=now-dt.timedelta(hours=1); end=now+dt.timedelta(days=2)
    ca_key=rsa.generate_private_key(65537,2048); server_key=rsa.generate_private_key(65537,2048)
    ca=x509.Name([x509.NameAttribute(NameOID.COMMON_NAME,'QA-DASH-Ephemeral-CA')])
    leaf=x509.Name([x509.NameAttribute(NameOID.COMMON_NAME,'10.0.2.2')])
    def builder(name,pub):
        return (x509.CertificateBuilder().serial_number(x509.random_serial_number()).subject_name(name).issuer_name(ca)
                .not_valid_before(begin).not_valid_after(end).public_key(pub))
    root=(builder(ca,ca_key.public_key()).add_extension(x509.BasicConstraints(ca=True,path_length=0),True)
          .add_extension(x509.KeyUsage(False,False,False,False,False,True,True,False,False),True).sign(ca_key,hashes.SHA256()))
    crt=(builder(leaf,server_key.public_key()).add_extension(x509.BasicConstraints(ca=False,path_length=None),True)
         .add_extension(x509.KeyUsage(True,False,True,False,False,False,False,False,False),True)
         .add_extension(x509.ExtendedKeyUsage([ExtendedKeyUsageOID.SERVER_AUTH]),False)
         .add_extension(x509.SubjectAlternativeName([x509.IPAddress(ipaddress.ip_address('10.0.2.2')),x509.IPAddress(ipaddress.ip_address('127.0.0.1'))]),False)
         .sign(ca_key,hashes.SHA256()))
    # CA private key remains in the disposable process and is never written.
    for fname,body in [('ca.crt',root.public_bytes(serialization.Encoding.PEM)),('s.crt',crt.public_bytes(serialization.Encoding.PEM)),
           ('s.key',server_key.private_bytes(serialization.Encoding.PEM,serialization.PrivateFormat.PKCS8,serialization.NoEncryption()))]:
        with (directory/fname).open('xb') as f:f.write(body)
if __name__=='__main__':main(sys.argv[1])
