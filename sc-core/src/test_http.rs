//! Small loopback-only server for deterministic transport tests.
use std::io::{BufRead, BufReader, Write};
use std::net::TcpListener;
use std::time::Duration;

pub fn serve(
    requests: usize,
    respond: impl Fn(&str) -> &'static str + Send + 'static,
) -> (reqwest::Client, url::Url) {
    let listener = TcpListener::bind("127.0.0.1:0").unwrap();
    let base = url::Url::parse(&format!("http://{}/", listener.local_addr().unwrap())).unwrap();
    let timeout = Duration::from_secs(5);
    std::thread::spawn(move || {
        for connection in listener.incoming().take(requests) {
            let mut socket = connection.unwrap();
            socket.set_read_timeout(Some(timeout)).unwrap();
            let request = BufReader::new(&socket)
                .lines()
                .map(|line| line.unwrap())
                .take_while(|line| !line.is_empty())
                .collect::<Vec<_>>()
                .join("\n");
            let response = respond(&request);
            socket.write_all(response.as_bytes()).unwrap();
        }
    });
    let client = reqwest::Client::builder()
        .no_proxy()
        .timeout(timeout)
        .build()
        .unwrap();
    (client, base)
}
