

package com.watabou.utils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedList;
import java.util.List;
import java.util.PriorityQueue;

public class Graph {

	public static <T extends Node> void setPrice( List<T> nodes, int value ) {
		for (T node : nodes) {
			node.price( value );
		}
	}
	
	public static <T extends Node> void buildDistanceMap( Collection<T> nodes, Node focus ) {

		int maxPrice = 0;
		for (T node : nodes) {
			node.distance( Integer.MAX_VALUE );
			maxPrice = Math.max( maxPrice, node.price() );
		}

		if (maxPrice < 1) {
			// a free edge is an endless source of shorter routes for the queue below
			buildDistanceMapSpfa( nodes, focus );
			return;
		}

		// Dijkstra with lazy deletion: nodes leave the queue in order of
		// distance, so each one is expanded once at its final distance and a
		// superseded queue entry is dropped on arrival. The SPFA below settled
		// nodes in arrival order and re-expanded most of them several times -
		// half the generation time of a 128x128 level. Same distances either way.
		PriorityQueue<Entry> queue = new PriorityQueue<>( ENTRY_ORDER );
		focus.distance( 0 );
		queue.add( new Entry( focus, 0 ) );

		while (!queue.isEmpty()) {

			Entry entry = queue.poll();
			Node node = entry.node;
			int distance = entry.distance;

			if (node.distance() != distance ) {
				continue;
			}

			int next = distance + node.price();

			Node[] edges = node.edgesArray();
			if (edges != null) {
				for (Node edge : edges) {
					relax( edge, next, queue );
				}
			} else {
				for (Node edge : node.edges()) {
					relax( edge, next, queue );
				}
			}
		}
	}

	private static void relax( Node edge, int distance, PriorityQueue<Entry> queue ) {
		if (edge.distance() > distance ) {
			edge.distance( distance );
			queue.add( new Entry( edge, distance ) );
		}
	}

	private static final Comparator<Entry> ENTRY_ORDER = Comparator.comparingInt( entry -> entry.distance );

	private static final class Entry {
		final Node node;
		final int distance;

		Entry( Node node, int distance ) {
			this.node = node;
			this.distance = distance;
		}
	}

	private static <T extends Node> void buildDistanceMapSpfa( Collection<T> nodes, Node focus ) {

		LinkedList<Node> queue = new LinkedList<>();

		focus.distance( 0 );
		queue.add( focus );

		while (!queue.isEmpty()) {

			Node node = queue.poll();
			int distance = node.distance();
			int price = node.price();

			for (Node edge : node.edges()) {
				if (edge.distance() > distance + price) {
					queue.add( edge );
					edge.distance( distance + price );
				}
			}
		}
	}

	@SuppressWarnings("unchecked")
	public static <T extends Node> List<T> buildPath(T from, T to) {
		
		List<T> path = new ArrayList<>();
		
		T room = from;
		while (room != to) {
			
			int min = room.distance();
			T next = null;
			
			Collection<? extends Node> edges = room.edges();
			
			for (Node edge : edges) {
				
				int distance = edge.distance();
				if (distance < min) {
					min = distance;
					next = (T)edge;
				}
			}
			
			if (next == null) {
				return null;
			}
			
			path.add( next );
			room = next;
		}
		
		return path;
	}
	
	public interface Node {
		
		int distance();
		void distance( int value );
		
		int price();
		void price( int value );
		
		Collection<? extends Node> edges();

		// A snapshot of edges() for algorithms that walk the same node many
		// times - null when the node has none cached (then edges() is used)
		default Node[] edgesArray() {
			return null;
		}

	}
}
