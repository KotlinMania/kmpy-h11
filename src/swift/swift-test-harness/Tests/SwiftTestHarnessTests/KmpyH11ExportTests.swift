import Foundation
import KmpyH11
import KotlinRuntime
import KotlinRuntimeSupport
#if canImport(Testing)
import Testing

private func makeKotlinBytes(_ string: String) -> ExportedKotlinPackages.kotlin.ByteArray {
    let raw = Array(string.utf8)
    return ExportedKotlinPackages.kotlin.ByteArray(size: Int32(raw.count)) { idx in
        Int8(bitPattern: raw[Int(idx)])
    }
}

private func readKotlinBytes(_ bytes: ExportedKotlinPackages.kotlin.ByteArray) -> String {
    let count = Int(bytes.size)
    var out = [UInt8]()
    out.reserveCapacity(count)
    for i in 0..<count {
        out.append(UInt8(bitPattern: bytes._get(index: Int32(i))))
    }
    return String(decoding: out, as: UTF8.self)
}

@Suite("KmpyH11 Swift Export Tests")
struct KmpyH11ExportTests {
    @Test("H11 core types, ReceiveBuffer, Connection, and ConnectionState export and run via Swift Export")
    func testH11RoundTripExports() throws {
        #expect(ExportedKotlinPackages.io.github.kotlinmania.h11.version == "0.16.0")

        let buffer = ExportedKotlinPackages.io.github.kotlinmania.h11.ReceiveBuffer()
        _ = buffer.iadd(byteslike: makeKotlinBytes("GET /hello HTTP/1.1\r\nHost: example.com\r\n\r\nbody"))
        #expect(buffer.len() > 0)
        #expect(!buffer.isNextLineObviouslyInvalidRequestLine())
        let extractedLines = buffer.maybeExtractLines()
        #expect(extractedLines?.count == 2)
        #expect(readKotlinBytes(buffer.bytes()) == "body")

        let emptyHeaders = ExportedKotlinPackages.io.github.kotlinmania.h11.Headers(fullItems: [])
        let client = ExportedKotlinPackages.io.github.kotlinmania.h11.Connection(
            ourRole: ExportedKotlinPackages.io.github.kotlinmania.h11.CLIENT.shared,
            maxIncompleteEventSize: 16384
        )
        let server = ExportedKotlinPackages.io.github.kotlinmania.h11.Connection(
            ourRole: ExportedKotlinPackages.io.github.kotlinmania.h11.SERVER.shared,
            maxIncompleteEventSize: 16384
        )

        let reqHeaders = ExportedKotlinPackages.io.github.kotlinmania.h11.Headers(
            fullItems: [[makeKotlinBytes("Host"), makeKotlinBytes("host"), makeKotlinBytes("example.com")]]
        )
        let req = ExportedKotlinPackages.io.github.kotlinmania.h11.Request(
            method: makeKotlinBytes("GET"),
            headers: reqHeaders,
            target: makeKotlinBytes("/index.html"),
            httpVersion: makeKotlinBytes("1.1"),
            kmParsed: false
        )
        let reqWire = client.send(event: req)
        #expect(reqWire != nil)
        let eomWire = client.send(
            event: ExportedKotlinPackages.io.github.kotlinmania.h11.EndOfMessage(headers: emptyHeaders, kmParsed: false)
        )
        #expect(eomWire != nil)

        if let reqWire {
            server.receiveData(data: reqWire)
        }
        if let eomWire {
            server.receiveData(data: eomWire)
        }

        let serverEvent1 = server.nextEvent() as? ExportedKotlinPackages.io.github.kotlinmania.h11.Request
        #expect(serverEvent1 != nil)
        if let serverEvent1 {
            #expect(readKotlinBytes(serverEvent1.method) == "GET")
            #expect(readKotlinBytes(serverEvent1.target) == "/index.html")
            #expect(serverEvent1.headers.len() == 1)
        }
        let serverEvent2 = server.nextEvent() as? ExportedKotlinPackages.io.github.kotlinmania.h11.EndOfMessage
        #expect(serverEvent2 != nil)

        let resp = ExportedKotlinPackages.io.github.kotlinmania.h11.Response(
            headers: emptyHeaders,
            statusCode: 200,
            httpVersion: makeKotlinBytes("1.1"),
            reason: makeKotlinBytes("OK"),
            kmParsed: false
        )
        let respWire = server.send(event: resp)
        let bodyWire = server.send(
            event: ExportedKotlinPackages.io.github.kotlinmania.h11.Data(
                data: makeKotlinBytes("ok"),
                chunkStart: false,
                chunkEnd: false
            )
        )
        #expect(respWire != nil)
        #expect(bodyWire != nil)
        if let respWire {
            client.receiveData(data: respWire)
        }
        if let bodyWire {
            client.receiveData(data: bodyWire)
        }
        let clientEvent1 = client.nextEvent() as? ExportedKotlinPackages.io.github.kotlinmania.h11.Response
        #expect(clientEvent1?.statusCode == 200)
        let clientEvent2 = client.nextEvent() as? ExportedKotlinPackages.io.github.kotlinmania.h11.Data
        if let clientEvent2 {
            #expect(readKotlinBytes(clientEvent2.data) == "ok")
        } else {
            Issue.record("Expected Data event")
        }

        let connState = ExportedKotlinPackages.io.github.kotlinmania.h11.ConnectionState()
        #expect(connState.pendingSwitchProposals.isEmpty)
        #expect(connState.keepAlive)
    }
}
#elseif canImport(XCTest)
import XCTest

private func makeKotlinBytes(_ string: String) -> ExportedKotlinPackages.kotlin.ByteArray {
    let raw = Array(string.utf8)
    return ExportedKotlinPackages.kotlin.ByteArray(size: Int32(raw.count)) { idx in
        Int8(bitPattern: raw[Int(idx)])
    }
}

final class KmpyH11ExportTests: XCTestCase {
    func testH11RoundTripExports() throws {
        XCTAssertEqual(ExportedKotlinPackages.io.github.kotlinmania.h11.version, "0.16.0")
        let buffer = ExportedKotlinPackages.io.github.kotlinmania.h11.ReceiveBuffer()
        _ = buffer.iadd(byteslike: makeKotlinBytes("GET / HTTP/1.1\r\nHost: a\r\n\r\n"))
        XCTAssertEqual(buffer.maybeExtractLines()?.count, 2)
        let connState = ExportedKotlinPackages.io.github.kotlinmania.h11.ConnectionState()
        XCTAssertTrue(connState.pendingSwitchProposals.isEmpty)
    }
}
#endif
