package barfsuite.ui;

import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

import java.nio.file.FileAlreadyExistsException;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.net.ConnectException;
import java.net.MalformedURLException;
import java.net.SocketTimeoutException;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.nio.file.AccessDeniedException;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.FileSystemException;
import java.nio.file.NoSuchFileException;
import javax.net.ssl.SSLHandshakeException;
import java.security.cert.CertificateException;

/** The friendly reason a failed operation gives the user, instead of the exception's own words. */
public final class FailureReasonTest {

    public void run() {
        Harness.suite("failure reason");

        Harness.test("a missing exception says the reason, never the message", () -> {
            Expect.equal(Ui.failureReason(null), Lang.t("an unexpected error occurred", "ocorreu um erro inesperado"),
                    "null exception");
            Expect.equal(Ui.failureReason(new NoSuchFileException("/secret/path.txt")),
                    Lang.t("the file or folder does not exist or has moved", "o arquivo ou a pasta não existe ou não está mais no lugar"),
                    "a file that is not there hides its path");
            Expect.equal(Ui.failureReason(new FileNotFoundException("C:/Users/me/secret.txt")),
                    Lang.t("the file or folder does not exist or has moved", "o arquivo ou a pasta não existe ou não está mais no lugar"),
                    "a file not found hides its path");
        });

        Harness.test("file troubles name the file trouble", () -> {
            Expect.equal(Ui.failureReason(new FileAlreadyExistsException("already.txt")),
                    Lang.t("a file of that name already exists", "já existe um arquivo com esse nome"),
                    "a name already taken");
            Expect.equal(Ui.failureReason(new DirectoryNotEmptyException("full/")),
                    Lang.t("the folder is not empty", "a pasta não está vazia"),
                    "a folder with something in it");
            Expect.equal(Ui.failureReason(new FileSystemException("locked.txt")),
                    Lang.t("the system refused the file operation", "o sistema recusou a operação no arquivo"),
                    "a file the system would not open");
            Expect.equal(Ui.failureReason(new IOException("anything at all")),
                    Lang.t("the file could not be read or written", "o arquivo não pôde ser lido ou gravado"),
                    "an ordinary IO failure");
        });

        Harness.test("denials say access was denied, however the system words it", () -> {
            Expect.equal(Ui.failureReason(new AccessDeniedException("locked.txt")),
                    Lang.t("access was denied by the system", "o acesso foi negado pelo sistema"),
                    "a denial from the file system");
            Expect.equal(Ui.failureReason(new SecurityException("no entry")),
                    Lang.t("access was denied by the system", "o acesso foi negado pelo sistema"),
                    "a denial from the security manager");
            Expect.equal(Ui.failureReason(new IOException("Permission Denied")),
                    Lang.t("access was denied by the system", "o acesso foi negado pelo sistema"),
                    "a denial in the message, in any case");
            Expect.equal(Ui.failureReason(new IOException("Access is denied.")),
                    Lang.t("access was denied by the system", "o acesso foi negado pelo sistema"),
                    "a denial as Windows words it");
        });

        Harness.test("network troubles name the network trouble", () -> {
            Expect.equal(Ui.failureReason(new ConnectException("refused")),
                    Lang.t("the connection was refused", "a conexão foi recusada"),
                    "a port with nobody home");
            Expect.equal(Ui.failureReason(new UnknownHostException("nowhere.example")),
                    Lang.t("the server could not be reached", "o servidor não pôde ser alcançado"),
                    "a name that resolves to nothing");
            Expect.equal(Ui.failureReason(new SocketTimeoutException("timed out")),
                    Lang.t("the connection timed out", "a conexão expirou"),
                    "a server too slow to answer");
            Expect.equal(Ui.failureReason(new SSLHandshakeException("bad certificate")),
                    Lang.t("the secure connection failed", "a conexão segura falhou"),
                    "a handshake that failed");
            Expect.equal(Ui.failureReason(new CertificateException("unparsable")),
                    Lang.t("the secure connection failed", "a conexão segura falhou"),
                    "a certificate that will not parse");
        });

        Harness.test("the rest say what a user can act on", () -> {
            Expect.equal(Ui.failureReason(new MalformedURLException("htp:/bad")),
                    Lang.t("the address is not valid", "o endereço não é válido"),
                    "an address with no scheme");
            Expect.equal(Ui.failureReason(new URISyntaxException("http://[", "no closing bracket")),
                    Lang.t("the address is not valid", "o endereço não é válido"),
                    "an address that will not parse");
            Expect.equal(Ui.failureReason(new OutOfMemoryError("heap exhausted")),
                    Lang.t("the computer ran out of memory", "o computador ficou sem memória"),
                    "a machine out of memory");
            Expect.equal(Ui.failureReason(new RuntimeException("??")),
                    Lang.t("an unexpected error occurred", "ocorreu um erro inesperado"),
                    "anything unclassified");
        });

        Harness.test("a failure line is what the app was doing, then the reason", () -> {
            IOException e = new IOException();
            Expect.equal(Ui.failureLogged("Could not save the project", "Não foi possível salvar o projeto", e),
                    Lang.t("Could not save the project", "Não foi possível salvar o projeto") + ": "
                            + Lang.t("the file could not be read or written", "o arquivo não pôde ser lido ou gravado"),
                    "the line names the work and the reason");
        });
    }
}
