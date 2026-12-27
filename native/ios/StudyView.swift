import SwiftUI

struct Entry: Decodable, Identifiable {
    struct Content: Decodable {
        let word: String
        let meanings: [String]
        let synonyms: [String]?
        let language: String?
    }
    let id: UUID
    let content: Content
}

struct StudyView: View {
    let entries: [Entry]
    @State private var recall = false
    @State private var revealed = false
    @State private var deck: [Entry] = []

    var body: some View {
        VStack(spacing: 20) {
            if let current = deck.last {
                Button("Çık") { deck = [] }
                Button {
                    if recall && !revealed {
                        revealed = true
                    } else {
                        revealed = false
                        deck.removeLast()
                        if deck.isEmpty {
                            deck = entries.shuffled()
                            if deck.count > 1 && deck.last?.id == current.id {
                                deck.swapAt(0, deck.count - 1)
                            }
                        }
                    }
                } label: {
                    VStack(spacing: 18) {
                        Text(current.content.word).font(.largeTitle.bold())
                        if !recall || revealed {
                            Text(current.content.meanings.joined(separator: ", ")).font(.title2)
                            Text((current.content.synonyms ?? []).joined(separator: ", ")).foregroundStyle(.secondary)
                        }
                        Text(recall && !revealed ? "Anlamı görmek için dokun" : "Sonraki kelime için dokun").font(.footnote)
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .contentShape(Rectangle())
                }.buttonStyle(.plain)
            } else {
                Text("Çalış").font(.largeTitle.bold())
                Picker("Çalışma modu", selection: $recall) {
                    Text("Hızlı Okuma").tag(false)
                    Text("Hatırlama").tag(true)
                }.pickerStyle(.segmented)
                if entries.isEmpty { Text("Önce sözlüğüne bir kelime ekle.") }
                Button("Çalışmaya Başla") {
                    revealed = false
                    deck = entries.shuffled()
                }.buttonStyle(.borderedProminent).disabled(entries.isEmpty)
            }
        }.padding()
    }
}
